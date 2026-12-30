package com.cybernet.internet_cafe_management;

import com.cybernet.internet_cafe_management.dto.request.StartSessionRequest;
import com.cybernet.internet_cafe_management.entity.Account;
import com.cybernet.internet_cafe_management.entity.Computer;
import com.cybernet.internet_cafe_management.repository.AccountRepository;
import com.cybernet.internet_cafe_management.repository.ComputerRepository;
import com.cybernet.internet_cafe_management.security.JwtService;
import com.cybernet.internet_cafe_management.service.SessionService;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/** The hourly price decides how long a customer plays: only an ADMIN sets it, and every change is audited. */
@SpringBootTest(properties = "rate-limiting.enabled=false")
class ComputerPriceIntegrationTest {
    @Autowired private WebApplicationContext context;
    @Autowired private JwtService jwt;
    @Autowired private AccountRepository accounts;
    @Autowired private ComputerRepository computers;
    @Autowired private SessionService sessionService;
    @Autowired private TransactionTemplate transaction;
    @Autowired private JdbcTemplate jdbc;

    private MockMvc mvc;
    private Account admin;
    private Account staff;
    private Computer computer;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        admin = createAccount(Account.Role.ADMIN, 0);
        staff = createAccount(Account.Role.STAFF, 0);
        computer = createComputer(Computer.Status.AVAILABLE);
    }

    @Test
    void staffCannotChangeAPrice() throws Exception {
        var response = send(put("/api/computers/{id}", computer.getId()), staff, fullUpdate(1, "AVAILABLE"));

        assertAll("STAFF PUT returned " + body(response),
                () -> assertEquals(403, response.getStatus(), "HTTP status"),
                () -> assertStoredPrice("10000.00"),
                () -> assertEquals(List.of(), priceAudits(), "price audits"));
        assertEquals("FORBIDDEN", JsonPath.read(body(response), "$.errorCode"));
    }

    @Test
    void staffCannotCreateAComputer() throws Exception {
        String code = newCode();
        var response = send(post("/api/computers"), staff, """
                {"code":"%s","ipAddress":"%s","zone":"STANDARD","pricePerHour":1}
                """.formatted(code, newIp()));

        assertAll("STAFF POST returned " + body(response),
                () -> assertEquals(403, response.getStatus(), "HTTP status"),
                () -> assertTrue(computers.findByCode(code).isEmpty(), "The computer was created"));
    }

    @Test
    void anAdminPriceChangeRecordsWhoWhichComputerAndBothPrices() throws Exception {
        var response = send(put("/api/computers/{id}", computer.getId()), admin, fullUpdate(15000, "AVAILABLE"));

        assertEquals(200, response.getStatus(), () -> "ADMIN PUT returned " + body(response));
        assertStoredPrice("15000.00");
        var audits = priceAudits();
        assertEquals(1, audits.size(), "price audits");
        var audit = audits.get(0);
        String details = (String) audit.get("details");
        assertAll(details,
                () -> assertEquals(admin.getPhone(), audit.get("actor_phone")),
                () -> assertEquals("ADMIN", audit.get("actor_role")),
                () -> assertTrue(details.contains(computer.getCode()), "computer code"),
                () -> assertTrue(details.matches("(?s).*\\b10000\\b.*\\b15000\\b.*"), "old price, then new price"));
    }

    @Test
    void anUpdateThatKeepsThePriceIsNotAPriceChange() throws Exception {
        var response = send(put("/api/computers/{id}", computer.getId()), admin, fullUpdate(10000, "MAINTENANCE"));

        assertEquals(200, response.getStatus(), () -> "ADMIN PUT returned " + body(response));
        assertEquals("MAINTENANCE", storedStatus());
        assertEquals(List.of(), priceAudits(), "price audits");
    }

    @Test
    void staffMovesAComputerInAndOutOfMaintenanceWithoutTouchingThePrice() throws Exception {
        // A price sent along with the status must be ignored, not saved.
        var toMaintenance = changeStatus(staff, "{\"status\":\"MAINTENANCE\",\"pricePerHour\":1}");
        assertEquals(200, toMaintenance.getStatus(), () -> "STAFF PATCH returned " + body(toMaintenance));
        assertEquals("MAINTENANCE", JsonPath.read(body(toMaintenance), "$.status"));
        assertEquals("MAINTENANCE", storedStatus());

        var toAvailable = changeStatus(staff, "{\"status\":\"AVAILABLE\"}");
        assertEquals(200, toAvailable.getStatus(), () -> "STAFF PATCH returned " + body(toAvailable));
        assertEquals("AVAILABLE", storedStatus());
        assertStoredPrice("10000.00");
        assertEquals(List.of(), priceAudits(), "price audits");
    }

    @Test
    void staffReleasesAComputerStuckInUseWithoutASession() throws Exception {
        computer = createComputer(Computer.Status.IN_USE);

        var response = changeStatus(staff, "{\"status\":\"AVAILABLE\"}");

        assertEquals(200, response.getStatus(), () -> "STAFF PATCH returned " + body(response));
        assertEquals("AVAILABLE", storedStatus());
    }

    @Test
    void theStatusOfAComputerWithARunningSessionCannotBeChanged() throws Exception {
        startSession();

        var response = changeStatus(staff, "{\"status\":\"MAINTENANCE\"}");

        assertEquals(400, response.getStatus(), () -> "STAFF PATCH returned " + body(response));
        assertEquals("ACTIVE_SESSION_EXISTS", JsonPath.read(body(response), "$.errorCode"));
        assertEquals("IN_USE", storedStatus());
    }

    @Test
    void onlyASessionPutsAComputerInUse() throws Exception {
        for (String request : List.of("{\"status\":\"IN_USE\"}", "{}")) {
            var response = changeStatus(staff, request);
            assertEquals(400, response.getStatus(), () -> request + " returned " + body(response));
            assertEquals("VALIDATION_ERROR", JsonPath.read(body(response), "$.errorCode"));
        }
        assertEquals("AVAILABLE", storedStatus());
    }

    @Test
    void customersCannotChangeAStatus() throws Exception {
        var response = changeStatus(createAccount(Account.Role.CUSTOMER, 0), "{\"status\":\"MAINTENANCE\"}");

        assertEquals(403, response.getStatus(), () -> "CUSTOMER PATCH returned " + body(response));
        assertEquals("AVAILABLE", storedStatus());
    }

    // Without the row lock the request would not see the uncommitted session, and would overwrite IN_USE.
    @Test
    void aStatusChangeWaitsForASessionThatIsBeingOpened() throws Exception {
        var pool = Executors.newSingleThreadExecutor();
        try {
            Future<MockHttpServletResponse> change = transaction.execute(tx -> {
                startSession();
                var pending = pool.submit(() -> changeStatus(staff, "{\"status\":\"MAINTENANCE\"}"));
                assertThrows(TimeoutException.class, () -> pending.get(2, TimeUnit.SECONDS),
                        "The status change must wait for the transaction that is opening the session");
                return pending;
            });
            var response = change.get(20, TimeUnit.SECONDS);

            assertEquals(400, response.getStatus(), () -> "STAFF PATCH returned " + body(response));
            assertEquals("ACTIVE_SESSION_EXISTS", JsonPath.read(body(response), "$.errorCode"));
            assertEquals("IN_USE", storedStatus());
        } finally {
            pool.shutdownNow();
        }
    }

    private void startSession() {
        sessionService.startSession(new StartSessionRequest(computer.getId(), null,
                createAccount(Account.Role.CUSTOMER, 60).getId()));
    }

    private MockHttpServletResponse changeStatus(Account caller, String json) throws Exception {
        return send(patch("/api/computers/{id}/status", computer.getId()), caller, json);
    }

    private MockHttpServletResponse send(MockHttpServletRequestBuilder request, Account caller, String json) throws Exception {
        return mvc.perform(request.header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt.generateAccessToken(caller))
                .contentType(MediaType.APPLICATION_JSON).content(json)).andReturn().getResponse();
    }

    private static String body(MockHttpServletResponse response) {
        return new String(response.getContentAsByteArray(), StandardCharsets.UTF_8);
    }

    // The body the computer form sends: every field, whatever changed.
    private String fullUpdate(int price, String status) {
        return """
                {"code":"%s","ipAddress":"%s","zone":"STANDARD","pricePerHour":%d,"status":"%s"}
                """.formatted(computer.getCode(), computer.getIpAddress(), price, status);
    }

    // Read the columns directly so the assertions never compare against an entity held in memory.
    private void assertStoredPrice(String expected) {
        assertEquals(new BigDecimal(expected), jdbc.queryForObject(
                "SELECT price_per_hour FROM computers WHERE id = ?", BigDecimal.class, computer.getId()), "price_per_hour");
    }

    private String storedStatus() {
        return jdbc.queryForObject("SELECT status FROM computers WHERE id = ?", String.class, computer.getId());
    }

    private List<Map<String, Object>> priceAudits() {
        return jdbc.queryForList("SELECT actor_phone, actor_role, details FROM audit_logs "
                + "WHERE action = 'UPDATE_COMPUTER_PRICE' AND entity_name = 'Computer' AND entity_id = ?", computer.getId());
    }

    private static String newCode() {
        return "PRICE-" + UUID.randomUUID().toString().substring(0, 10).toUpperCase();
    }

    private static String newIp() {
        var random = java.util.concurrent.ThreadLocalRandom.current();
        return "10.77.%d.%d".formatted(random.nextInt(256), random.nextInt(1, 255));
    }

    private Computer createComputer(Computer.Status status) {
        Computer created = new Computer();
        created.setCode(newCode());
        created.setIpAddress(newIp());
        created.setZone("STANDARD");
        created.setPricePerHour(BigDecimal.valueOf(10000));
        created.setStatus(status);
        return computers.saveAndFlush(created);
    }

    private Account createAccount(Account.Role role, int minutes) {
        Account account = new Account();
        account.setPhone("P" + UUID.randomUUID().toString().substring(0, 12));
        account.setName("Computer price fixture");
        account.setPasswordHash("unused");
        account.setRole(role);
        account.setRemainingMinutes(minutes);
        return accounts.saveAndFlush(account);
    }
}
