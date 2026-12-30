package com.cybernet.internet_cafe_management;

import com.cybernet.internet_cafe_management.entity.Account;
import com.cybernet.internet_cafe_management.entity.PlaytimeMinutes;
import com.cybernet.internet_cafe_management.entity.TimePurchase;
import com.cybernet.internet_cafe_management.repository.AccountRepository;
import com.cybernet.internet_cafe_management.repository.TimePurchaseRepository;
import com.cybernet.internet_cafe_management.security.JwtService;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * 10,000 VND buys 60 standard minutes, rounded half up, and a sale starts at 15 minutes (2,500 VND).
 * A sale that says otherwise is refused, never corrected.
 */
@SpringBootTest(properties = "rate-limiting.enabled=false")
class TimePurchaseMinutesIntegrationTest {
    @Autowired private WebApplicationContext context;
    @Autowired private JwtService jwt;
    @Autowired private AccountRepository accounts;
    @Autowired private TimePurchaseRepository purchases;

    private MockMvc mvc;
    private Account staff;
    private Account customer;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        staff = createAccount(Account.Role.STAFF);
        customer = createAccount(Account.Role.CUSTOMER);
    }

    @ParameterizedTest(name = "{0} minutes for {1} VND by {2}")
    @CsvSource({"600,10000,CASH,60", "600,10000,QR,60", "61,10250,CASH,62", "19,3333,CASH,20"})
    void minutesThatDoNotMatchTheAmountAreRefusedAndNothingIsSaved(int minutes, int amount, String method, int expected)
            throws Exception {
        for (String key : new String[] {null, UUID.randomUUID().toString()}) {
            var response = create(minutes, amount, method, key);

            assertAll("POST returned " + body(response),
                    () -> assertEquals(400, response.getStatus(), "HTTP status"),
                    () -> assertEquals(List.of(), savedMinutes(), "saved purchases"));
            assertEquals("VALIDATION_ERROR", JsonPath.read(body(response), "$.errorCode"));
            String message = JsonPath.read(body(response), "$.message");
            assertTrue(message.contains("phải là " + expected + " phút"), message);
        }
    }

    // 2,417 to 2,499 VND also round to 15 minutes, so the amount is what has to reach the minimum.
    // 7 minutes for 1,333 VND breaks both rules: "it must be 8 minutes" would only lead to a second refusal.
    @ParameterizedTest(name = "{0} minutes for {1} VND by {2}")
    @CsvSource({"14,2333,CASH", "14,2333,QR", "15,2417,CASH", "15,2499,QR", "7,1333,CASH"})
    void aSaleBelowTheMinimumIsRefusedAndNothingIsSaved(int minutes, int amount, String method) throws Exception {
        for (String key : new String[] {null, UUID.randomUUID().toString()}) {
            var response = create(minutes, amount, method, key);

            assertAll("POST returned " + body(response),
                    () -> assertEquals(400, response.getStatus(), "HTTP status"),
                    () -> assertEquals(List.of(), savedMinutes(), "saved purchases"));
            assertEquals("VALIDATION_ERROR", JsonPath.read(body(response), "$.errorCode"));
            assertEquals("Mua giờ tối thiểu là 15 phút (2.500đ).", JsonPath.read(body(response), "$.message"));
        }
    }

    @ParameterizedTest(name = "{0} minutes for {1} VND")
    @CsvSource({"15,2500", "20,3333", "62,10250", "60,10000"})
    void minutesRoundedHalfUpAreAccepted(int minutes, int amount) throws Exception {
        var response = create(minutes, amount, "CASH", UUID.randomUUID().toString());

        assertEquals(201, response.getStatus(), () -> "POST returned " + body(response));
        assertEquals(List.of(minutes), savedMinutes());
        // A package priced by amount follows the same rule.
        assertEquals(minutes, PlaytimeMinutes.minutes("Goi le", "PLAYTIME", BigDecimal.valueOf(amount)));
    }

    @Test
    void aRefusedSaleLeavesItsKeyFreeForTheCorrectedOne() throws Exception {
        String key = UUID.randomUUID().toString();
        assertEquals(400, create(61, 10250, "CASH", key).getStatus());

        var corrected = create(62, 10250, "CASH", key);

        assertEquals(201, corrected.getStatus(), () -> "POST returned " + body(corrected));
        assertEquals(List.of(62), savedMinutes());
    }

    // Purchases saved before these rules: customers may already have paid for them.
    @ParameterizedTest(name = "{0} minutes for {1} VND")
    @CsvSource({"61,10250", "8,1333"})
    void aPendingPurchaseSavedBeforeTheRulesIsStillReplayedAndConfirmed(int minutes, int amount) throws Exception {
        String key = UUID.randomUUID().toString();
        TimePurchase old = savePending(minutes, amount, key);

        var replay = create(minutes, amount, "QR", key);
        assertEquals(201, replay.getStatus(), () -> "POST returned " + body(replay));
        assertEquals(old.getId(), ((Number) JsonPath.read(body(replay), "$.id")).longValue());

        var confirmed = settle(old, "confirm");
        assertEquals(200, confirmed.getStatus(), () -> "PATCH returned " + body(confirmed));
        assertEquals(minutes, accounts.findById(customer.getId()).orElseThrow().getRemainingMinutes());
        assertEquals(List.of(minutes), savedMinutes());
    }

    @Test
    void aPendingPurchaseBelowTheMinimumCanStillBeCancelled() throws Exception {
        TimePurchase old = savePending(8, 1333, UUID.randomUUID().toString());

        var cancelled = settle(old, "cancel");

        assertEquals(200, cancelled.getStatus(), () -> "PATCH returned " + body(cancelled));
        assertEquals("CANCELLED", JsonPath.read(body(cancelled), "$.status"));
        assertEquals(0, accounts.findById(customer.getId()).orElseThrow().getRemainingMinutes());
    }

    private TimePurchase savePending(int minutes, int amount, String key) {
        TimePurchase old = new TimePurchase();
        old.setAccount(customer);
        old.setMinutes(minutes);
        old.setAmount(BigDecimal.valueOf(amount));
        old.setPaymentMethod(TimePurchase.PaymentMethod.QR);
        old.setStatus(TimePurchase.Status.PENDING_PAYMENT);
        old.setIdempotencyActorId(staff.getId());
        old.setIdempotencyKey(key);
        return purchases.saveAndFlush(old);
    }

    private MockHttpServletResponse settle(TimePurchase purchase, String action) throws Exception {
        return mvc.perform(patch("/api/time-purchases/{id}/" + action, purchase.getId())
                .header(HttpHeaders.AUTHORIZATION, staffToken())).andReturn().getResponse();
    }

    private MockHttpServletResponse create(int minutes, int amount, String method, String key) throws Exception {
        var request = post("/api/time-purchases").header(HttpHeaders.AUTHORIZATION, staffToken())
                .contentType(MediaType.APPLICATION_JSON).content("""
                        {"accountId":%d,"minutes":%d,"amount":%d,"paymentMethod":"%s"}
                        """.formatted(customer.getId(), minutes, amount, method));
        if (key != null) request.header("Idempotency-Key", key);
        return mvc.perform(request).andReturn().getResponse();
    }

    private static String body(MockHttpServletResponse response) {
        return new String(response.getContentAsByteArray(), StandardCharsets.UTF_8);
    }

    private List<Integer> savedMinutes() {
        return purchases.findByAccountIdOrderByCreatedAtDesc(customer.getId()).stream().map(TimePurchase::getMinutes).toList();
    }

    private String staffToken() {
        return "Bearer " + jwt.generateAccessToken(staff);
    }

    private Account createAccount(Account.Role role) {
        Account account = new Account();
        account.setPhone("M" + UUID.randomUUID().toString().substring(0, 12));
        account.setName("Purchase minutes fixture");
        account.setPasswordHash("unused");
        account.setRole(role);
        return accounts.saveAndFlush(account);
    }
}
