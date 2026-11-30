package com.cybernet.internet_cafe_management;

import com.cybernet.internet_cafe_management.dto.request.StartSessionRequest;
import com.cybernet.internet_cafe_management.dto.request.TransferComputerRequest;
import com.cybernet.internet_cafe_management.dto.request.UpdateComputerRequest;
import com.cybernet.internet_cafe_management.entity.Account;
import com.cybernet.internet_cafe_management.entity.Computer;
import com.cybernet.internet_cafe_management.entity.Session;
import com.cybernet.internet_cafe_management.repository.AccountRepository;
import com.cybernet.internet_cafe_management.repository.ComputerRepository;
import com.cybernet.internet_cafe_management.repository.SessionRepository;
import com.cybernet.internet_cafe_management.service.ComputerService;
import com.cybernet.internet_cafe_management.service.SessionService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
class SessionConsistencyIntegrationTest {
    @Autowired AccountRepository accounts;
    @Autowired ComputerRepository computers;
    @Autowired SessionRepository sessions;
    @Autowired ComputerService computerService;
    @Autowired SessionService sessionService;
    @Autowired TransactionTemplate transaction;
    @Autowired JdbcTemplate jdbc;

    @Test
    void smallCreditsCombineAndUseThePurchasedTariff() {
        Account customer = customer("0903006461", 20);
        Computer machine = machine("PARTIAL-01", "10.18.0.41", 20_000);
        var opened = sessionService.startSession(new StartSessionRequest(machine.getId(), null, customer.getId()));
        LocalDateTime expiry = sessions.findById(opened.getId()).orElseThrow().getExpiresAt();
        computerService.updateComputer(machine.getId(),
                UpdateComputerRequest.builder().pricePerHour(BigDecimal.valueOf(50_000)).build());

        var first = transaction.execute(tx -> sessionService.creditPurchasedMinutes(customer.getId(), 1));
        var second = transaction.execute(tx -> sessionService.creditPurchasedMinutes(customer.getId(), 1));
        assertEquals(0, first.machineMinutes());
        assertEquals(1, second.machineMinutes());
        assertEquals(opened.getId(), second.sessionId());
        assertEquals(0, second.pricePerHour().compareTo(BigDecimal.valueOf(20_000)));
        assertEquals(expiry.plusMinutes(1), sessions.findById(opened.getId()).orElseThrow().getExpiresAt());
    }

    @Test
    void expiryRestoresCreditThatCouldNotBuyAMachineMinute() {
        Account customer = customer("0903006462", 20);
        Computer machine = machine("PARTIAL-02", "10.18.0.42", 20_000);
        var opened = sessionService.startSession(new StartSessionRequest(machine.getId(), null, customer.getId()));
        transaction.executeWithoutResult(tx -> sessionService.creditPurchasedMinutes(customer.getId(), 1));
        jdbc.update("UPDATE sessions SET expires_at = ? WHERE id = ?", LocalDateTime.now().minusSeconds(2), opened.getId());
        sessionService.autoEndExpiredSession(opened.getId());

        assertEquals(1, accounts.findById(customer.getId()).orElseThrow().getRemainingMinutes());
        assertEquals(Session.Status.ENDED, sessions.findById(opened.getId()).orElseThrow().getStatus());
        assertEquals(Computer.Status.AVAILABLE, computers.findById(machine.getId()).orElseThrow().getStatus());
    }

    @Test
    void closingAnExpiredLegacyDuplicatePreservesTheOtherActiveSession() {
        Account customer = customer("0903006467", 60);
        Computer machine = machine("LEGACY-01", "10.18.0.50", 10_000);
        var ongoing = sessionService.startSession(new StartSessionRequest(machine.getId(), null, customer.getId()));
        Session expired = new Session();
        expired.setAccount(customer);
        expired.setComputer(machine);
        expired.setStartedAt(LocalDateTime.now().minusHours(3));
        expired.setExpiresAt(LocalDateTime.now().minusHours(2));
        Long expiredId = sessions.saveAndFlush(expired).getId();

        sessionService.autoEndExpiredSession(expiredId);

        assertEquals(Session.Status.ENDED, sessions.findById(expiredId).orElseThrow().getStatus());
        assertEquals(Session.Status.ACTIVE, sessions.findById(ongoing.getId()).orElseThrow().getStatus());
        assertEquals(60, accounts.findById(customer.getId()).orElseThrow().getRemainingMinutes());
        assertEquals(Computer.Status.IN_USE, computers.findById(machine.getId()).orElseThrow().getStatus());
    }

    @Test
    void simultaneousMachineEditDoesNotDiscardSessionStatusOrPrice() throws Exception {
        Account customer = customer("0903006463", 60);
        Computer machine = machine("CONCURRENT-01", "10.18.0.43", 10_000);
        var pool = Executors.newFixedThreadPool(2);
        var start = new CountDownLatch(1);
        try {
            var opening = pool.submit(() -> {
                start.await();
                return sessionService.startSession(new StartSessionRequest(machine.getId(), null, customer.getId()));
            });
            var edit = pool.submit(() -> {
                start.await();
                return computerService.updateComputer(machine.getId(),
                        UpdateComputerRequest.builder().pricePerHour(BigDecimal.valueOf(20_000)).build());
            });
            start.countDown();
            var opened = opening.get(10, TimeUnit.SECONDS);
            edit.get(10, TimeUnit.SECONDS);
            var persisted = computers.findById(machine.getId()).orElseThrow();
            assertEquals(Computer.Status.IN_USE, persisted.getStatus());
            assertEquals(0, persisted.getPricePerHour().compareTo(BigDecimal.valueOf(20_000)));
            assertEquals(Session.Status.ACTIVE, sessions.findById(opened.getId()).orElseThrow().getStatus());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void rolledBackStartLeavesNoSessionMachineChangeOrSuccessAudit() {
        Account customer = customer("0903006464", 60);
        Computer machine = machine("ROLLBACK-01", "10.18.0.44", 10_000);
        Long rolledBackSession = transaction.execute(tx -> {
            Long id = sessionService.startSession(new StartSessionRequest(machine.getId(), null, customer.getId())).getId();
            tx.setRollbackOnly();
            return id;
        });
        assertTrue(sessions.findById(rolledBackSession).isEmpty());
        assertEquals(Computer.Status.AVAILABLE, computers.findById(machine.getId()).orElseThrow().getStatus());
        assertEquals(60, accounts.findById(customer.getId()).orElseThrow().getRemainingMinutes());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM audit_logs WHERE action = ? AND entity_id = ?",
                Integer.class, "START_SESSION", rolledBackSession));
    }

    @Test
    void repeatedTransfersKeepTheOpeningAtTheFirstMachine() {
        Account customer = customer("0903006465", 180);
        Computer first = machine("MOVE-01", "10.18.0.45", 10_000);
        Computer second = machine("MOVE-02", "10.18.0.46", 10_000);
        Computer third = machine("MOVE-03", "10.18.0.47", 10_000);
        var opened = sessionService.startSession(new StartSessionRequest(first.getId(), null, customer.getId()));
        var today = LocalDate.now();
        transfer(opened.getId(), second.getId());
        transfer(opened.getId(), third.getId());

        assertEquals(1, usage(first, today).getTotalSessions());
        assertEquals(0, usage(second, today).getTotalSessions());
        assertEquals(0, usage(third, today).getTotalSessions());
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM session_computer_segments WHERE session_id = ?",
                Integer.class, opened.getId()));
        assertThrows(IllegalStateException.class, () -> computerService.deleteComputer(first.getId()));
    }

    @Test
    void reportClipsMachineIntervalsAtMidnightAndExpiry() {
        Account customer = customer("0903006466", 0);
        Computer first = machine("NIGHT-01", "10.18.0.48", 10_000);
        Computer second = machine("NIGHT-02", "10.18.0.49", 10_000);
        LocalDate day = LocalDate.of(2025, 6, 10);
        LocalDateTime midnight = day.plusDays(1).atStartOfDay();
        Session historical = new Session();
        historical.setAccount(customer);
        historical.setComputer(second);
        historical.setStartedAt(midnight.minusMinutes(30));
        historical.setComputerSegmentStartedAt(midnight.plusMinutes(15));
        historical.setExpiresAt(midnight.plusMinutes(45));
        historical.setEndedAt(midnight.plusMinutes(55));
        historical.setStatus(Session.Status.ENDED);
        Long id = sessions.saveAndFlush(historical).getId();
        transaction.executeWithoutResult(tx -> sessions.insertComputerSegment(id, first.getId(),
                midnight.minusMinutes(30), midnight.plusMinutes(15), true));

        assertEquals(30, usage(first, day).getTotalMinutesUsed());
        assertEquals(1, usage(first, day).getTotalSessions());
        assertEquals(15, usage(first, day.plusDays(1)).getTotalMinutesUsed());
        assertEquals(30, usage(second, day.plusDays(1)).getTotalMinutesUsed());
        assertEquals(0, usage(second, day.plusDays(1)).getTotalSessions());
    }

    private void transfer(Long id, Long to) {
        var request = new TransferComputerRequest();
        request.setToComputerId(to);
        sessionService.transferComputer(id, request);
    }

    private SessionRepository.ComputerUsageRow usage(Computer machine, LocalDate date) {
        LocalDateTime end = date.plusDays(1).atStartOfDay();
        return sessions.findComputerUsage(date.atStartOfDay(), end, end).stream()
                .filter(row -> row.getComputerId().equals(machine.getId()))
                .findFirst().orElseThrow();
    }

    private Account customer(String phone, int minutes) {
        Account account = new Account();
        account.setPhone(phone);
        account.setName("Session consistency test");
        account.setPasswordHash("unused-by-service-test");
        account.setRemainingMinutes(minutes);
        return accounts.saveAndFlush(account);
    }

    private Computer machine(String code, String ip, int rate) {
        Computer computer = new Computer();
        computer.setCode(code);
        computer.setIpAddress(ip);
        computer.setZone("STANDARD");
        computer.setPricePerHour(BigDecimal.valueOf(rate));
        computer.setStatus(Computer.Status.AVAILABLE);
        return computers.saveAndFlush(computer);
    }
}
