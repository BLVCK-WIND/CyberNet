package com.cybernet.internet_cafe_management;

import com.cybernet.internet_cafe_management.entity.Account;
import com.cybernet.internet_cafe_management.entity.Computer;
import com.cybernet.internet_cafe_management.repository.AccountRepository;
import com.cybernet.internet_cafe_management.repository.ComputerRepository;
import com.cybernet.internet_cafe_management.security.JwtService;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * No screen uses POST /api/sessions/login yet, so it is off unless app.machine-login.enabled is true.
 * This class sets nothing: it checks the default. Phase3SecurityIntegrationTest covers the endpoint turned on.
 */
@SpringBootTest(properties = "rate-limiting.enabled=false")
class MachineLoginDisabledIntegrationTest {
    private static final String PASSWORD = "customer-password";

    enum Caller { RIGHT_PASSWORD, WRONG_PASSWORD, UNKNOWN_PHONE, RIGHT_PASSWORD_WITH_STAFF_TOKEN }

    @Autowired private WebApplicationContext context;
    @Autowired private JwtService jwt;
    @Autowired private AccountRepository accounts;
    @Autowired private ComputerRepository computers;
    @Autowired private JdbcTemplate jdbc;
    @MockitoSpyBean private PasswordEncoder passwordEncoder;

    private MockMvc mvc;
    private Account customer;
    private Computer computer;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        customer = createAccount(Account.Role.CUSTOMER);
        computer = new Computer();
        computer.setCode("OFF-" + UUID.randomUUID().toString().substring(0, 10));
        computer.setIpAddress(UUID.randomUUID().toString());
        computer.setPricePerHour(BigDecimal.valueOf(10_000));
        computer = computers.saveAndFlush(computer);
        clearInvocations(passwordEncoder);
    }

    @ParameterizedTest
    @EnumSource(Caller.class)
    void everyCallerGetsTheSameAnswerAndNoSessionStarts(Caller caller) throws Exception {
        int auditsBefore = count("SELECT COUNT(*) FROM audit_logs");
        String phone = caller == Caller.UNKNOWN_PHONE ? "0999999999" : customer.getPhone();
        String password = caller == Caller.WRONG_PASSWORD ? "not-the-password" : PASSWORD;
        var request = post("/api/sessions/login").contentType(MediaType.APPLICATION_JSON).content("""
                {"phone":"%s","password":"%s","computerCode":"%s"}
                """.formatted(phone, password, computer.getCode()));
        if (caller == Caller.RIGHT_PASSWORD_WITH_STAFF_TOKEN) {
            request.header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt.generateAccessToken(createAccount(Account.Role.STAFF)));
            clearInvocations(passwordEncoder);
        }

        var response = mvc.perform(request).andReturn().getResponse();

        String body = new String(response.getContentAsByteArray(), StandardCharsets.UTF_8);
        Map<String, Object> answer = JsonPath.read(body, "$");
        answer.remove("timestamp");
        // The whole body is compared, so nothing in it can tell a known phone from an unknown one.
        assertAll(caller + " returned " + response.getStatus() + " " + body,
                () -> assertEquals(404, response.getStatus(), "HTTP status"),
                () -> assertEquals(Map.of("status", 404, "errorCode", "NOT_FOUND",
                        "message", "Đăng nhập tại máy trạm đang tắt."), answer, "answer"),
                () -> assertEquals(0, count("SELECT COUNT(*) FROM sessions WHERE computer_id = ?", computer.getId()), "sessions"),
                () -> assertEquals("AVAILABLE", jdbc.queryForObject("SELECT status FROM computers WHERE id = ?",
                        String.class, computer.getId()), "computers.status"),
                () -> assertEquals(auditsBefore, count("SELECT COUNT(*) FROM audit_logs"), "audit_logs"),
                () -> verify(passwordEncoder, never()).matches(any(), any()));
    }

    private int count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Integer.class, args);
    }

    private Account createAccount(Account.Role role) {
        Account account = new Account();
        account.setPhone("L" + UUID.randomUUID().toString().substring(0, 12));
        account.setName("Machine login fixture");
        account.setPasswordHash(passwordEncoder.encode(PASSWORD));
        account.setRole(role);
        account.setRemainingMinutes(120);
        return accounts.saveAndFlush(account);
    }
}
