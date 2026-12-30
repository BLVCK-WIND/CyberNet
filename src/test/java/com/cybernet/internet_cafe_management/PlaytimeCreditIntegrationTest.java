package com.cybernet.internet_cafe_management;

import com.cybernet.internet_cafe_management.entity.Account;
import com.cybernet.internet_cafe_management.entity.Computer;
import com.cybernet.internet_cafe_management.repository.AccountRepository;
import com.cybernet.internet_cafe_management.repository.ComputerRepository;
import com.cybernet.internet_cafe_management.security.JwtService;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Playtime is only credited by a confirmed time purchase or a confirmed order. */
@SpringBootTest(properties = "rate-limiting.enabled=false")
class PlaytimeCreditIntegrationTest {
    @Autowired private WebApplicationContext context;
    @Autowired private JwtService jwt;
    @Autowired private AccountRepository accounts;
    @Autowired private ComputerRepository computers;
    @Autowired private JdbcTemplate jdbc;

    private MockMvc mvc;
    private Account customer;
    private String staffToken;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        customer = createAccount(Account.Role.CUSTOMER, 120);
        staffToken = token(createAccount(Account.Role.STAFF, 0));
    }

    @ParameterizedTest
    @EnumSource(value = Account.Role.class, names = {"STAFF", "ADMIN"})
    void aSessionCannotBeExtendedWithoutAPurchaseOrOrder(Account.Role role) throws Exception {
        // The session must exist and be ACTIVE: an unknown id already answered 404 before the endpoint was removed.
        long sessionId = startSession(10_000);
        String callerToken = token(createAccount(role, 0));
        int minutesBefore = storedMinutes();
        LocalDateTime expiryBefore = storedExpiry(sessionId);

        MvcResult result = mvc.perform(patch("/api/sessions/{id}/extend", sessionId)
                        .header(HttpHeaders.AUTHORIZATION, callerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"extraMinutes\":60}"))
                .andReturn();

        String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        int minutesAfter = storedMinutes();
        LocalDateTime expiryAfter = storedExpiry(sessionId);
        assertAll(role + " PATCH /api/sessions/" + sessionId + "/extend returned " + body,
                () -> assertEquals(404, result.getResponse().getStatus(), "HTTP status"),
                () -> assertEquals(minutesBefore, minutesAfter, "accounts.remaining_minutes"),
                () -> assertEquals(expiryBefore, expiryAfter, "sessions.expires_at"));
        assertEquals("NOT_FOUND", JsonPath.read(body, "$.errorCode"));
    }

    @Test
    void confirmingATimePurchaseExtendsTheActiveSessionAtItsTariff() throws Exception {
        long sessionId = startSession(20_000);
        long purchaseId = readId(mvc.perform(post("/api/time-purchases")
                        .header(HttpHeaders.AUTHORIZATION, staffToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"accountId":%d,"minutes":60,"amount":10000,"paymentMethod":"CASH"}
                                """.formatted(customer.getId())))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING_PAYMENT")).andReturn());
        int minutesBefore = storedMinutes();
        LocalDateTime expiryBefore = storedExpiry(sessionId);

        mvc.perform(patch("/api/time-purchases/{id}/confirm", purchaseId).header(HttpHeaders.AUTHORIZATION, staffToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.appliedSessionId").value(sessionId))
                .andExpect(jsonPath("$.appliedMachineMinutes").value(30));

        assertEquals(minutesBefore + 60, storedMinutes());
        assertEquals(expiryBefore.plusMinutes(30), storedExpiry(sessionId),
                "60 standard minutes buy 30 minutes at the session's 20,000/hour tariff");
    }

    // Read the columns directly so the assertions never compare against an entity held in memory.
    private int storedMinutes() {
        return jdbc.queryForObject("SELECT remaining_minutes FROM accounts WHERE id = ?", Integer.class, customer.getId());
    }

    private LocalDateTime storedExpiry(long sessionId) {
        return jdbc.queryForObject("SELECT expires_at FROM sessions WHERE id = ?", LocalDateTime.class, sessionId);
    }

    private long startSession(int pricePerHour) throws Exception {
        Computer computer = new Computer();
        computer.setCode("CREDIT-" + UUID.randomUUID().toString().substring(0, 10));
        computer.setIpAddress(UUID.randomUUID().toString());
        computer.setPricePerHour(BigDecimal.valueOf(pricePerHour));
        computer = computers.saveAndFlush(computer);
        return readId(mvc.perform(post("/api/sessions/start").header(HttpHeaders.AUTHORIZATION, staffToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"accountId":%d,"computerId":%d}
                                """.formatted(customer.getId(), computer.getId())))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("ACTIVE")).andReturn());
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
        account.setName("Playtime credit fixture");
        account.setPasswordHash("unused");
        account.setRole(role);
        account.setRemainingMinutes(minutes);
        return accounts.saveAndFlush(account);
    }
}
