package com.cybernet.internet_cafe_management;

import com.cybernet.internet_cafe_management.dto.request.CreateTimePurchaseRequest;
import com.cybernet.internet_cafe_management.dto.response.TimePurchaseResponse;
import com.cybernet.internet_cafe_management.entity.Account;
import com.cybernet.internet_cafe_management.entity.TimePurchase.PaymentMethod;
import com.cybernet.internet_cafe_management.repository.AccountRepository;
import com.cybernet.internet_cafe_management.repository.TimePurchaseRepository;
import com.cybernet.internet_cafe_management.security.JwtService;
import com.cybernet.internet_cafe_management.service.ReportService;
import com.cybernet.internet_cafe_management.service.TimePurchaseService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
class TimePurchaseIdempotencyIntegrationTest {
    @Autowired private AccountRepository accounts;
    @Autowired private TimePurchaseRepository purchases;
    @Autowired private TimePurchaseService purchaseService;
    @Autowired private ReportService reports;
    @Autowired private JwtService jwt;
    @Autowired private WebApplicationContext context;

    @Test
    void concurrentCreateAndReplayAfterConfirmationOnlyCreditAndRecordOneSale() throws Exception {
        Account cashier = account(Account.Role.STAFF);
        Account customer = account(Account.Role.CUSTOMER);
        String key = UUID.randomUUID().toString();
        BigDecimal amount = BigDecimal.valueOf(10000);
        CreateTimePurchaseRequest request = new CreateTimePurchaseRequest(customer.getId(), 60, amount, PaymentMethod.CASH);
        LocalDate date = LocalDate.now();
        BigDecimal previousRevenue = reports.getRevenueSummary(date, date).getTotalTimePurchaseRevenue();

        TimePurchaseResponse original;
        var start = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(2);
        try {
            var first = executor.submit(() -> {
                start.await();
                return purchaseService.createTimePurchase(request, cashier.getId(), key);
            });
            var retry = executor.submit(() -> {
                start.await();
                return purchaseService.createTimePurchase(request, cashier.getId(), key);
            });
            start.countDown();
            original = first.get(20, TimeUnit.SECONDS);
            assertEquals(original.getId(), retry.get(20, TimeUnit.SECONDS).getId());
        } finally {
            executor.shutdownNow();
        }

        purchaseService.confirmTimePurchase(original.getId(), cashier.getId());
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        String json = """
                {"accountId":%d,"minutes":60,"amount":10000.00,"paymentMethod":"CASH"}
                """.formatted(customer.getId());
        mvc.perform(post("/api/time-purchases").header("Idempotency-Key", key)
                        .header("Authorization", "Bearer " + jwt.generateAccessToken(cashier))
                        .contentType(MediaType.APPLICATION_JSON).content(json))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(original.getId()))
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.appliedMachineMinutes").value(0));
        mvc.perform(post("/api/time-purchases").header("Idempotency-Key", key)
                        .header("Authorization", "Bearer " + jwt.generateAccessToken(cashier))
                        .contentType(MediaType.APPLICATION_JSON).content(json.replace("10000.00", "12000.00")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("CONFLICT"));
        assertEquals(1, purchases.findByAccountIdOrderByCreatedAtDesc(customer.getId()).size());
        assertEquals(60, accounts.findById(customer.getId()).orElseThrow().getRemainingMinutes());
        assertEquals(0, amount.compareTo(reports.getRevenueSummary(date, date)
                .getTotalTimePurchaseRevenue().subtract(previousRevenue)));

        Account anotherCashier = account(Account.Role.STAFF);
        var separateSale = purchaseService.createTimePurchase(request, anotherCashier.getId(), key);
        assertNotEquals(original.getId(), separateSale.getId());
    }

    private Account account(Account.Role role) {
        Account account = new Account();
        account.setName("POS integration fixture");
        account.setPhone(UUID.randomUUID().toString().substring(0, 16));
        account.setPasswordHash("unused");
        account.setRole(role);
        return accounts.save(account);
    }
}
