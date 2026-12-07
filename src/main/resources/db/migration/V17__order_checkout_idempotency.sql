CREATE TABLE order_checkout_requests (
    actor_id BIGINT NOT NULL,
    idempotency_key CHAR(36) NOT NULL,
    request_fingerprint CHAR(64) NOT NULL,
    order_id BIGINT NULL,
    PRIMARY KEY (actor_id, idempotency_key),
    UNIQUE KEY uq_order_checkout_order (order_id),
    CONSTRAINT fk_order_checkout_order FOREIGN KEY (order_id) REFERENCES orders(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
