package com.cybernet.internet_cafe_management;

import com.cybernet.internet_cafe_management.dto.request.LoginRequest;
import com.cybernet.internet_cafe_management.dto.request.UpdateAccountRequest;
import com.cybernet.internet_cafe_management.entity.Account;
import com.cybernet.internet_cafe_management.repository.AccountRepository;
import com.cybernet.internet_cafe_management.service.AccountService;
import com.cybernet.internet_cafe_management.service.AuthService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.test.context.ActiveProfiles;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

@SpringBootTest(properties = {
        "jwt.secret=isolated-prod-test-secret-with-at-least-32-bytes",
        "app.bootstrap-admin.phone=0994000009",
        "app.bootstrap-admin.password=staging-test-password-only"
})
@ActiveProfiles("prod")
class ProductionAdminBootstrapIntegrationTest {
    @Autowired private AccountRepository accounts;
    @Autowired private AuthService auth;
    @Autowired private AccountService accountService;
    @Autowired private Environment environment;

    @Test
    void firstStartupRevokesDemoCredentialsAndCreatesConfiguredAdmin() {
        assertEquals(Account.DISABLED_DEMO_PASSWORD_HASH, accounts.findByPhone("0901111111").orElseThrow().getPasswordHash());
        assertEquals(Account.DISABLED_DEMO_PASSWORD_HASH, accounts.findByPhone("0902222222").orElseThrow().getPasswordHash());
        assertThrows(IllegalArgumentException.class,
                () -> auth.login(request("0901111111", "admin123")));
        assertThrows(IllegalArgumentException.class,
                () -> auth.login(request("0902222222", "staff123")));

        Account admin = accounts.findByPhone("0994000009").orElseThrow();
        assertEquals(Account.Role.ADMIN, admin.getRole());
        assertNotNull(auth.login(request(admin.getPhone(), "staging-test-password-only")).getAccessToken());
    }

    @Test
    void disabledDemoAdminDoesNotPermitRemovingTheOnlyUsableAdmin() {
        Account admin = accounts.findByPhone("0994000009").orElseThrow();
        UpdateAccountRequest demote = new UpdateAccountRequest();
        demote.setName(admin.getName());
        demote.setRole(Account.Role.STAFF);

        assertThrows(IllegalArgumentException.class, () -> accountService.updateAccount(admin.getId(), demote, true));
        assertEquals(Account.Role.ADMIN, accounts.findById(admin.getId()).orElseThrow().getRole());
    }

    @Test
    void machineLoginIsOffInProduction() {
        assertEquals("false", environment.getProperty("app.machine-login.enabled"));
    }

    private LoginRequest request(String phone, String password) {
        LoginRequest request = new LoginRequest();
        request.setPhone(phone);
        request.setPassword(password);
        return request;
    }
}
