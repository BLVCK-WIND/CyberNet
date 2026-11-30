-- Synthetic staff identities for the disposable HTTP smoke database.
INSERT INTO accounts (phone, name, password_hash, role, remaining_minutes, auth_generation) VALUES
    ('0000000001', 'CI E2E admin', '$2a$10$Y6uyGA/XueSjk.FOZ54hue0Jj9YxQid9aLfnvxvxiv66qVeEFZ8W2', 'ADMIN', 0, UUID()),
    ('0000000002', 'CI E2E staff', '$2a$10$tPO/L4megTSrg7s0Xp3K8ufKVxZUwpa83o2cCfwLFPHxNbVGYUSoK', 'STAFF', 0, UUID());
