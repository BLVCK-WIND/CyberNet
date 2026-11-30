package com.cybernet.internet_cafe_management.config;

import com.cybernet.internet_cafe_management.entity.Account;
import com.cybernet.internet_cafe_management.repository.AccountRepository;
import com.cybernet.internet_cafe_management.repository.RefreshTokenRepository;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.data.domain.Pageable;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.util.Set;

@Component
@Profile("prod")
class ProductionAdminBootstrap implements SmartInitializingSingleton {
    // Historical seeds may have been used in records and remain valid foreign-key targets.
    private static final Set<String> DEMO_HASHES = Set.of(
            "$2a$10$wU05z8zQ0Z6Pj9O33d2qG.bYJc37E1hKkIwhZtO3Z1q4wI9fV7G6G",
            "$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy"
    );
    private static final Set<String> DEMO_PASSWORDS = Set.of("admin123", "staff123");

    private final AccountRepository accounts;
    private final RefreshTokenRepository refreshTokens;
    private final PasswordEncoder passwordEncoder;
    private final TransactionTemplate transactions;
    private final String phone;
    private final String password;

    ProductionAdminBootstrap(AccountRepository accounts, RefreshTokenRepository refreshTokens,
                             PasswordEncoder passwordEncoder, PlatformTransactionManager transactionManager,
                             @Value("${app.bootstrap-admin.phone}") String phone,
                             @Value("${app.bootstrap-admin.password}") String password,
                             @Value("${spring.datasource.password}") String databasePassword) {
        if (databasePassword.isBlank()) {
            throw new IllegalStateException("DB_PASSWORD must be set in production.");
        }
        this.accounts = accounts;
        this.refreshTokens = refreshTokens;
        this.passwordEncoder = passwordEncoder;
        this.transactions = new TransactionTemplate(transactionManager);
        this.phone = phone.trim();
        this.password = password;
    }

    @Override
    public void afterSingletonsInstantiated() {
        transactions.executeWithoutResult(transaction -> {
            var admins = accounts.findByRole(Account.Role.ADMIN, Pageable.unpaged()).getContent();
            admins.forEach(this::revokeDemoCredentials);
            accounts.findByRole(Account.Role.STAFF, Pageable.unpaged()).forEach(this::revokeDemoCredentials);

            if (admins.stream().noneMatch(account -> !Account.DISABLED_DEMO_PASSWORD_HASH.equals(account.getPasswordHash()))) {
                bootstrapAdmin();
            }
        });
    }

    private void revokeDemoCredentials(Account account) {
        String hash = account.getPasswordHash();
        if (Account.DISABLED_DEMO_PASSWORD_HASH.equals(hash)) {
            return;
        }
        if (DEMO_HASHES.contains(hash) || DEMO_PASSWORDS.stream().anyMatch(candidate -> passwordEncoder.matches(candidate, hash))) {
            account.setPasswordHash(Account.DISABLED_DEMO_PASSWORD_HASH);
            account.rotateAuthGeneration();
            refreshTokens.deleteByAccountId(account.getId());
        }
    }

    private void bootstrapAdmin() {
        int passwordBytes = password.getBytes(StandardCharsets.UTF_8).length;
        if (!phone.matches("[0-9]{9,11}") || password.isBlank() || passwordBytes < 12 || passwordBytes > 72) {
            throw new IllegalStateException(
                    "Set BOOTSTRAP_ADMIN_PHONE and BOOTSTRAP_ADMIN_PASSWORD (12–72 UTF-8 bytes) before first production startup.");
        }
        Account admin = accounts.findByPhoneWithLock(phone).orElseGet(Account::new);
        if (admin.getId() != null && (admin.getRole() != Account.Role.ADMIN
                || !Account.DISABLED_DEMO_PASSWORD_HASH.equals(admin.getPasswordHash()))) {
            throw new IllegalStateException("BOOTSTRAP_ADMIN_PHONE must identify a new account or a disabled demo administrator.");
        }
        admin.setPhone(phone);
        if (admin.getId() == null) {
            admin.setName("Quản trị viên");
        }
        admin.setRole(Account.Role.ADMIN);
        admin.setPasswordHash(passwordEncoder.encode(password));
        admin.rotateAuthGeneration();
        accounts.save(admin);
    }
}
