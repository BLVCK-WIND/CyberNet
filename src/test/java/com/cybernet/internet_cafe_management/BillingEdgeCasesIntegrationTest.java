package com.cybernet.internet_cafe_management;

import com.cybernet.internet_cafe_management.dto.request.CreateOrderItemRequest;
import com.cybernet.internet_cafe_management.dto.request.CreateOrderRequest;
import com.cybernet.internet_cafe_management.entity.Account;
import com.cybernet.internet_cafe_management.entity.Item;
import com.cybernet.internet_cafe_management.entity.Order;
import com.cybernet.internet_cafe_management.repository.AccountRepository;
import com.cybernet.internet_cafe_management.repository.ComputerRepository;
import com.cybernet.internet_cafe_management.repository.ItemRepository;
import com.cybernet.internet_cafe_management.repository.TimePurchaseRepository;
import com.cybernet.internet_cafe_management.security.JwtService;
import com.cybernet.internet_cafe_management.service.OrderService;
import com.cybernet.internet_cafe_management.service.ReportService;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static com.cybernet.internet_cafe_management.config.CafeTimeZoneInitializer.CAFE_ZONE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {"payments.vietqr.bank-id=TESTBANK", "payments.vietqr.account-no=STAGING001"})
class BillingEdgeCasesIntegrationTest {
    @Autowired private WebApplicationContext context;
    @Autowired private AccountRepository accounts;
    @Autowired private ComputerRepository computers;
    @Autowired private ItemRepository items;
    @Autowired private TimePurchaseRepository purchases;
    @Autowired private JwtService jwt;
    @Autowired private OrderService orders;
    @Autowired private ReportService reports;

    private MockMvc mvc;
    private Account staff;
    private Account customer;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        staff = createAccount(Account.Role.STAFF);
        customer = createAccount(Account.Role.CUSTOMER);
    }

    @Test
    void aCreatedQrPurchaseHasAUsableQuoteOrIsRejectedBeforeSaving() throws Exception {
        MvcResult creation = createPurchase("10000.50", "QR");
        if (creation.getResponse().getStatus() == 400) {
            assertEquals("VALIDATION_ERROR", JsonPath.read(creation.getResponse().getContentAsString(), "$.errorCode"));
            assertTrue(purchases.findByAccountIdOrderByCreatedAtDesc(customer.getId()).isEmpty());
            return;
        }

        assertEquals(201, creation.getResponse().getStatus());
        long purchaseId = readId(creation);
        MvcResult quote = mvc.perform(get("/api/time-purchases/{id}/vietqr", purchaseId)
                        .header("Authorization", staffToken()))
                .andReturn();
        String quoteBody = quote.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertEquals(200, quote.getResponse().getStatus(), () ->
                "POST returned 201 and persisted purchase #" + purchaseId + " as "
                        + purchases.findById(purchaseId).orElseThrow().getStatus()
                        + ", but its quote returned: " + quoteBody);
    }

    @Test
    void aFractionalCashPurchaseIsRejectedBeforeSaving() throws Exception {
        MvcResult creation = createPurchase("10000.50", "CASH");
        assertEquals(400, creation.getResponse().getStatus(), () -> "VND has no minor unit, but POST returned "
                + creation.getResponse().getStatus() + " and saved " + purchases.findByAccountIdOrderByCreatedAtDesc(customer.getId())
                        .stream().map(p -> "#" + p.getId() + " " + p.getAmount() + " " + p.getStatus()).toList());
        assertEquals("VALIDATION_ERROR", JsonPath.read(creation.getResponse().getContentAsString(), "$.errorCode"));
        assertTrue(purchases.findByAccountIdOrderByCreatedAtDesc(customer.getId()).isEmpty());
    }

    @Test
    void aWholeAmountWrittenWithTrailingZerosStillGetsAQuote() throws Exception {
        MvcResult creation = createPurchase("10000.00", "QR");
        assertEquals(201, creation.getResponse().getStatus());
        mvc.perform(get("/api/time-purchases/{id}/vietqr", readId(creation)).header("Authorization", staffToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.amount").value("10000"));
    }

    @Test
    void retriesAndCancellationDoNotDuplicateBalanceOrRevenue() throws Exception {
        LocalDate start = LocalDate.now(CAFE_ZONE).minusDays(1);
        LocalDate end = start.plusDays(2);
        BigDecimal baseline = reports.getRevenueSummary(start, end).getTotalTimePurchaseRevenue();
        MvcResult sale = createPurchase("10000", "CASH");
        MvcResult abandoned = createPurchase(120, "20000", "CASH");
        assertEquals(201, sale.getResponse().getStatus());
        assertEquals(201, abandoned.getResponse().getStatus());
        long saleId = readId(sale);
        long abandonedId = readId(abandoned);

        mvc.perform(patch("/api/time-purchases/{id}/confirm", saleId).header("Authorization", staffToken()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CONFIRMED"));
        mvc.perform(patch("/api/time-purchases/{id}/confirm", saleId).header("Authorization", staffToken()))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errorCode").value("MALFORMED_REQUEST"));
        mvc.perform(patch("/api/time-purchases/{id}/cancel", abandonedId).header("Authorization", staffToken()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"));
        mvc.perform(patch("/api/time-purchases/{id}/confirm", abandonedId).header("Authorization", staffToken()))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errorCode").value("MALFORMED_REQUEST"));

        assertEquals(60, accounts.findById(customer.getId()).orElseThrow().getRemainingMinutes());
        assertEquals(0, new BigDecimal("10000").compareTo(reports.getRevenueSummary(start, end)
                .getTotalTimePurchaseRevenue().subtract(baseline)));
    }

    @Test
    void topSellingReportUsesOneRowPerItemAfterCatalogRename() {
        Item item = new Item();
        String originalName = "Audit food " + UUID.randomUUID();
        item.setName(originalName);
        item.setType(Item.Type.FOOD);
        item.setPrice(new BigDecimal("25000"));
        item = items.saveAndFlush(item);
        long itemId = item.getId();
        long firstOrder = placeAndConfirm(itemId, 2);

        item.setName(originalName + " renamed");
        items.saveAndFlush(item);
        placeAndConfirm(itemId, 3);
        assertEquals(originalName, orders.getOrderById(firstOrder).getItems().get(0).getItemName());

        LocalDate date = LocalDate.now(CAFE_ZONE);
        var rows = reports.getTopSellingItems(date.minusDays(1), date.plusDays(1), 100).stream()
                .filter(row -> row.getItemId().equals(itemId)).toList();
        assertEquals(1, rows.size(), () -> "Repeated item ID in report: " + rows);
        assertEquals(5, rows.get(0).getTotalQuantity());
        assertEquals(0, new BigDecimal("125000").compareTo(rows.get(0).getTotalRevenue()));
    }

    @Test
    void transferredSessionRemainsInBothMachinesHistory() throws Exception {
        customer.setRemainingMinutes(120);
        accounts.saveAndFlush(customer);
        long source = computers.findByCode("PC-01").orElseThrow().getId();
        long destination = computers.findByCode("PC-02").orElseThrow().getId();
        long sessionId = readId(mvc.perform(post("/api/sessions/start").header("Authorization", staffToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"accountId":%d,"computerId":%d}
                                """.formatted(customer.getId(), source)))
                .andExpect(status().isCreated()).andReturn());

        mvc.perform(patch("/api/sessions/{id}/transfer", sessionId).header("Authorization", staffToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"toComputerId":%d,"reason":"Test regular workstation change"}
                                """.formatted(destination)))
                .andExpect(status().isOk());
        mvc.perform(patch("/api/sessions/{id}/end", sessionId).header("Authorization", staffToken()))
                .andExpect(status().isOk());

        var destinationHistory = machineHistory(destination);
        assertTrue(destinationHistory.stream().anyMatch(id -> id.longValue() == sessionId));
        var sourceHistory = machineHistory(source);
        assertTrue(sourceHistory.stream().anyMatch(id -> id.longValue() == sessionId), () ->
                "Session #" + sessionId + " was run on the source machine before the transfer, but its history is " + sourceHistory);
    }

    private List<Number> machineHistory(long computerId) throws Exception {
        MvcResult result = mvc.perform(get("/api/sessions/computer/{id}", computerId)
                        .header("Authorization", staffToken()))
                .andExpect(status().isOk()).andReturn();
        return JsonPath.read(result.getResponse().getContentAsString(), "$.content[*].id");
    }

    private long placeAndConfirm(long itemId, int quantity) {
        var draft = new CreateOrderRequest(null, "PC-01", Order.PaymentMethod.CASH,
                List.of(new CreateOrderItemRequest(itemId, quantity)));
        long orderId = orders.createOrder(draft, customer.getPhone()).getId();
        orders.confirmOrder(orderId, staff.getId());
        return orderId;
    }

    private MvcResult createPurchase(String amount, String method) throws Exception {
        return createPurchase(60, amount, method);
    }

    private MvcResult createPurchase(int minutes, String amount, String method) throws Exception {
        return mvc.perform(post("/api/time-purchases").header("Authorization", staffToken())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON).content("""
                                {"accountId":%d,"minutes":%d,"amount":%s,"paymentMethod":"%s"}
                                """.formatted(customer.getId(), minutes, amount, method)))
                .andReturn();
    }

    private long readId(MvcResult result) throws Exception {
        Number id = JsonPath.read(result.getResponse().getContentAsString(), "$.id");
        return id.longValue();
    }

    private String staffToken() {
        return "Bearer " + jwt.generateAccessToken(staff);
    }

    private Account createAccount(Account.Role role) {
        Account account = new Account();
        account.setName("Billing audit " + role);
        account.setPhone("0" + String.format("%09d", Math.floorMod(UUID.randomUUID().getMostSignificantBits(), 1_000_000_000L)));
        account.setPasswordHash("test only");
        account.setRole(role);
        return accounts.saveAndFlush(account);
    }
}
