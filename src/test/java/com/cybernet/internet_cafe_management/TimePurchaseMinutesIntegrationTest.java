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

/** 10,000 VND buys 60 standard minutes, rounded half up. A sale that says otherwise is refused, never corrected. */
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
    @CsvSource({"600,1000,CASH,6", "600,1000,QR,6", "61,10250,CASH,62", "7,1333,CASH,8"})
    void minutesThatDoNotMatchTheAmountAreRefusedAndNothingIsSaved(int minutes, int amount, String method, int expected)
            throws Exception {
        for (String key : new String[] {null, UUID.randomUUID().toString()}) {
            var response = create(minutes, amount, method, key);

            assertAll("POST returned " + body(response),
                    () -> assertEquals(400, response.getStatus(), "HTTP status"),
                    () -> assertEquals(List.of(), savedMinutes(), "saved purchases"));
            assertEquals("VALIDATION_ERROR", JsonPath.read(body(response), "$.errorCode"));
            String message = JsonPath.read(body(response), "$.message");
            assertTrue(message.contains(expected + " phút"), message);
        }
    }

    @ParameterizedTest(name = "{0} minutes for {1} VND")
    @CsvSource({"8,1333", "62,10250", "60,10000"})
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

    // Purchases saved before this rule: customers may already have paid for them.
    @Test
    void aPendingPurchaseSavedBeforeTheRuleIsStillReplayedAndConfirmed() throws Exception {
        String key = UUID.randomUUID().toString();
        TimePurchase old = new TimePurchase();
        old.setAccount(customer);
        old.setMinutes(61);
        old.setAmount(BigDecimal.valueOf(10250));
        old.setPaymentMethod(TimePurchase.PaymentMethod.QR);
        old.setStatus(TimePurchase.Status.PENDING_PAYMENT);
        old.setIdempotencyActorId(staff.getId());
        old.setIdempotencyKey(key);
        old = purchases.saveAndFlush(old);

        var replay = create(61, 10250, "QR", key);
        assertEquals(201, replay.getStatus(), () -> "POST returned " + body(replay));
        assertEquals(old.getId(), ((Number) JsonPath.read(body(replay), "$.id")).longValue());

        var confirmed = mvc.perform(patch("/api/time-purchases/{id}/confirm", old.getId())
                .header(HttpHeaders.AUTHORIZATION, staffToken())).andReturn().getResponse();
        assertEquals(200, confirmed.getStatus(), () -> "PATCH returned " + body(confirmed));
        assertEquals(61, accounts.findById(customer.getId()).orElseThrow().getRemainingMinutes());
        assertEquals(List.of(61), savedMinutes());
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
