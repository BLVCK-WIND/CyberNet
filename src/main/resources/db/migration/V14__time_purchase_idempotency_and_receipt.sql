ALTER TABLE time_purchases
    ADD COLUMN idempotency_actor_id BIGINT NULL,
    ADD COLUMN idempotency_key VARCHAR(36) NULL,
    ADD COLUMN applied_machine_minutes BIGINT NULL,
    ADD COLUMN applied_session_id BIGINT NULL,
    ADD COLUMN applied_price_per_hour DECIMAL(10, 2) NULL,
    ADD CONSTRAINT uq_time_purchases_actor_key UNIQUE (idempotency_actor_id, idempotency_key);
