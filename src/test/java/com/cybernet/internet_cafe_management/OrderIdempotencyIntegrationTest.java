package com.cybernet.internet_cafe_management;

import com.cybernet.internet_cafe_management.dto.request.UpdateAccountRequest;
import com.cybernet.internet_cafe_management.entity.Account;
import com.cybernet.internet_cafe_management.entity.Computer;
import com.cybernet.internet_cafe_management.entity.Item;
import com.cybernet.internet_cafe_management.repository.AccountRepository;
import com.cybernet.internet_cafe_management.repository.ComputerRepository;
import com.cybernet.internet_cafe_management.repository.ItemRepository;
import com.cybernet.internet_cafe_management.repository.SessionRepository;
import com.cybernet.internet_cafe_management.security.JwtService;
import com.cybernet.internet_cafe_management.service.AccountService;
import com.cybernet.internet_cafe_management.service.ReportService;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static com.cybernet.internet_cafe_management.config.CafeTimeZoneInitializer.CAFE_ZONE;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "rate-limiting.enabled=false")
class OrderIdempotencyIntegrationTest {
    @Autowired private WebApplicationContext context;
    @Autowired private JwtService jwt;
    @Autowired private AccountRepository accounts;
    @Autowired private AccountService accountService;
    @Autowired private ComputerRepository computers;
    @Autowired private ItemRepository items;
    @Autowired private SessionRepository sessions;
    @Autowired private ReportService reports;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private JdbcTemplate jdbc;

    private MockMvc mvc;
    private Account customer;
    private String customerToken;
    private Account staff;
    private String staffToken;
    private Computer computer;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        customer = createAccount(Account.Role.CUSTOMER, 120);
        customerToken = token(customer);
        staff = createAccount(Account.Role.STAFF, 0);
        staffToken = token(staff);

        computer = new Computer();
        computer.setCode("ORDER-" + UUID.randomUUID().toString().substring(0, 10));
        computer.setIpAddress(UUID.randomUUID().toString());
        computer.setPricePerHour(BigDecimal.valueOf(10000));
        computer = computers.saveAndFlush(computer);
    }

    @Test
    void concurrentCheckoutOnlyCreatesAndCreditsOneOrderButNewKeyCreatesAnotherOrder() throws Exception {
        Item playtime = createItem(Item.Type.PLAYTIME, "1 hour");
        long sessionId = startSession();
        var initialExpiry = sessions.findById(sessionId).orElseThrow().getExpiresAt();
        LocalDate date = LocalDate.now(CAFE_ZONE);
        var revenueBefore = reports.getRevenueSummary(date.minusDays(1), date.plusDays(1));
        String key = UUID.randomUUID().toString();
        String body = checkoutAtTable(playtime, 1);

        long orderId;
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var first = pool.submit(() -> concurrentCheckout(ready, start, key, body));
            var retry = pool.submit(() -> concurrentCheckout(ready, start, key, body));
            assertTrue(ready.await(10, TimeUnit.SECONDS));
            start.countDown();
            orderId = first.get(20, TimeUnit.SECONDS);
            assertEquals(orderId, retry.get(20, TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
        }
        assertHistory(customerToken, 1);

        confirm(orderId).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CONFIRMED"));
        createOrder(customerToken, key, body)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(orderId))
                .andExpect(jsonPath("$.status").value("CONFIRMED"));
        confirm(orderId).andExpect(status().isBadRequest()).andExpect(jsonPath("$.errorCode").value("ORDER_NOT_PENDING"));

        long newOrderId = readId(createOrder(customerToken, UUID.randomUUID().toString(), body)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING_PAYMENT")).andReturn());
        assertNotEquals(orderId, newOrderId);
        assertHistory(customerToken, 2);
        assertEquals(180, accounts.findById(customer.getId()).orElseThrow().getRemainingMinutes());
        assertEquals(initialExpiry.plusMinutes(60), sessions.findById(sessionId).orElseThrow().getExpiresAt());
        var revenueAfter = reports.getRevenueSummary(date.minusDays(1), date.plusDays(1));
        assertEquals(1, revenueAfter.getTotalOrders() - revenueBefore.getTotalOrders());
        assertEquals(0, playtime.getPrice().compareTo(
                revenueAfter.getTotalOrderRevenue().subtract(revenueBefore.getTotalOrderRevenue())));
    }

    @Test
    void replayReturnsCurrentStatusAndOriginalSnapshotsAfterSessionAndCatalogChange() throws Exception {
        Item item = createItem(Item.Type.FOOD, "Original dish");
        long sessionId = startSession();
        String originalName = item.getName();
        String key = UUID.randomUUID().toString();
        String body = checkoutForSession(sessionId, item, "QR");
        long orderId = readId(createOrder(customerToken, key, body).andExpect(status().isCreated()).andReturn());

        mvc.perform(patch("/api/orders/{id}/notify-transferred", orderId).header(HttpHeaders.AUTHORIZATION, customerToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("WAITING_CONFIRMATION"));
        mvc.perform(patch("/api/sessions/{id}/end", sessionId).header(HttpHeaders.AUTHORIZATION, staffToken))
                .andExpect(status().isOk());
        item.setName("Renamed " + originalName);
        item.setPrice(BigDecimal.valueOf(24000));
        item.setAvailable(false);
        items.saveAndFlush(item);

        createOrder(customerToken, key, body)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(orderId))
                .andExpect(jsonPath("$.status").value("WAITING_CONFIRMATION"))
                .andExpect(jsonPath("$.sessionId").value(sessionId))
                .andExpect(jsonPath("$.computerCode").value(computer.getCode()))
                .andExpect(jsonPath("$.items[0].itemName").value(originalName))
                .andExpect(jsonPath("$.totalAmount").value(10000));
        createOrder(customerToken, UUID.randomUUID().toString(), body)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errorCode").value("SESSION_NOT_ACTIVE"));
        assertHistory(customerToken, 1);
    }

    @Test
    void rollbackRemovesOrderAndCheckoutClaimAndSameKeyCanBeRetried() throws Exception {
        Item item = createItem(Item.Type.FOOD, "Rolled back order");
        String key = UUID.randomUUID().toString();
        String body = checkoutAtTable(item, 1);

        var transaction = new TransactionTemplate(transactionManager);
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        transaction.executeWithoutResult(transactionStatus -> {
            long attemptedOrderId = assertDoesNotThrow(() -> readId(createOrder(customerToken, key, body)
                    .andExpect(status().isCreated()).andReturn()));
            Long attachedOrderId = jdbc.queryForObject("""
                    SELECT o.id FROM order_checkout_requests c JOIN orders o ON o.id = c.order_id
                    WHERE c.actor_id = ? AND c.idempotency_key = ?
                    """, Long.class, customer.getId(), key);
            assertEquals(attemptedOrderId, attachedOrderId);
            transactionStatus.setRollbackOnly();
        });

        assertHistory(customerToken, 0);
        assertEquals(0L, jdbc.queryForObject("""
                SELECT COUNT(*) FROM order_checkout_requests WHERE actor_id = ? AND idempotency_key = ?
                """, Long.class, customer.getId(), key));

        long orderId = readId(createOrder(customerToken, key, body).andExpect(status().isCreated()).andReturn());
        createOrder(customerToken, key, body).andExpect(status().isCreated()).andExpect(jsonPath("$.id").value(orderId));
        assertHistory(customerToken, 1);
    }

    @Test
    void sameKeyRejectsChangedPayloadAndIsScopedToTheAuthenticatedActor() throws Exception {
        Item item = createItem(Item.Type.FOOD, "Table order");
        Account otherCustomer = createAccount(Account.Role.CUSTOMER, 0);
        String otherToken = token(otherCustomer);
        String key = UUID.randomUUID().toString();
        String body = checkoutAtTable(item, 1);
        long orderId = readId(createOrder(customerToken, key, body).andExpect(status().isCreated()).andReturn());

        createOrder(customerToken, key, checkoutAtTable(item, 2))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.errorCode").value("CONFLICT"));
        long otherOrderId = readId(createOrder(otherToken, key, body)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.customerPhone").value(otherCustomer.getPhone())).andReturn());
        assertNotEquals(orderId, otherOrderId);
        assertHistory(customerToken, 1);
        assertHistory(otherToken, 1);
    }

    @Test
    void formerStaffCannotUseAnOldKeyToAccessSomeoneElsesOrder() throws Exception {
        Item item = createItem(Item.Type.FOOD, "Counter order");
        long sessionId = startSession();
        String body = checkoutForSession(sessionId, item, "CASH");
        String key = UUID.randomUUID().toString();
        createOrder(staffToken, key, body)
                .andExpect(status().isCreated()).andExpect(jsonPath("$.customerPhone").value(customer.getPhone()));

        accountService.updateAccount(staff.getId(), new UpdateAccountRequest(staff.getName(), null, Account.Role.CUSTOMER), true);
        createOrder(staffToken, key, body)
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.errorCode").value("AUTH_ROLE_CHANGED"));
        String freshToken = token(accounts.findById(staff.getId()).orElseThrow());
        createOrder(freshToken, key, body)
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.errorCode").value("FORBIDDEN"));
        assertHistory(customerToken, 1);
        assertHistory(freshToken, 0);
    }

    @Test
    void invalidKeyIsRejectedAndRequestsWithoutAKeyStillCreateSeparateOrders() throws Exception {
        String body = checkoutAtTable(createItem(Item.Type.FOOD, "Legacy checkout"), 1);
        createOrder(customerToken, "not-a-uuid", body)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"));
        assertHistory(customerToken, 0);

        long first = readId(createOrder(customerToken, null, body).andExpect(status().isCreated()).andReturn());
        long second = readId(createOrder(customerToken, null, body).andExpect(status().isCreated()).andReturn());
        assertNotEquals(first, second);
        assertHistory(customerToken, 2);
    }

    private long concurrentCheckout(CountDownLatch ready, CountDownLatch start, String key, String body) throws Exception {
        ready.countDown();
        assertTrue(start.await(10, TimeUnit.SECONDS));
        return readId(createOrder(customerToken, key, body).andExpect(status().isCreated()).andReturn());
    }

    private ResultActions createOrder(String authorization, String key, String body) throws Exception {
        var request = post("/api/orders").header(HttpHeaders.AUTHORIZATION, authorization)
                .contentType(MediaType.APPLICATION_JSON).content(body);
        if (key != null) {
            request.header("Idempotency-Key", key);
        }
        return mvc.perform(request);
    }

    private void assertHistory(String authorization, int total) throws Exception {
        mvc.perform(get("/api/orders/my-orders").header(HttpHeaders.AUTHORIZATION, authorization))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(total));
    }

    private long startSession() throws Exception {
        return readId(mvc.perform(post("/api/sessions/start").header(HttpHeaders.AUTHORIZATION, staffToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"accountId":%d,"computerId":%d}
                                """.formatted(customer.getId(), computer.getId())))
                .andExpect(status().isCreated()).andReturn());
    }

    private ResultActions confirm(long orderId) throws Exception {
        return mvc.perform(patch("/api/orders/{id}/confirm", orderId).header(HttpHeaders.AUTHORIZATION, staffToken));
    }

    private String checkoutAtTable(Item item, int quantity) {
        return """
                {"computerCode":"%s","paymentMethod":"CASH","items":[{"itemId":%d,"quantity":%d}]}
                """.formatted(computer.getCode(), item.getId(), quantity);
    }

    private String checkoutForSession(long sessionId, Item item, String paymentMethod) {
        return """
                {"sessionId":%d,"paymentMethod":"%s","items":[{"itemId":%d,"quantity":1}]}
                """.formatted(sessionId, paymentMethod, item.getId());
    }

    private long readId(MvcResult result) throws Exception {
        Number id = JsonPath.read(result.getResponse().getContentAsString(), "$.id");
        return id.longValue();
    }

    private String token(Account account) {
        return "Bearer " + jwt.generateAccessToken(account);
    }

    private Account createAccount(Account.Role role, int minutes) {
        Account account = new Account();
        account.setPhone("T" + UUID.randomUUID().toString().substring(0, 12));
        account.setName("Order idempotency fixture");
        account.setPasswordHash("unused");
        account.setRole(role);
        account.setRemainingMinutes(minutes);
        return accounts.saveAndFlush(account);
    }

    private Item createItem(Item.Type type, String name) {
        Item item = new Item();
        item.setName(name + " " + UUID.randomUUID());
        item.setType(type);
        item.setPrice(BigDecimal.valueOf(10000));
        return items.saveAndFlush(item);
    }
}
