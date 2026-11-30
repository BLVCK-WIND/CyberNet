ALTER TABLE sessions
    ADD COLUMN computer_segment_started_at DATETIME(6) NULL;

CREATE TABLE session_computer_segments (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    session_id BIGINT NOT NULL,
    computer_id BIGINT NOT NULL,
    started_at DATETIME(6) NOT NULL,
    ended_at DATETIME(6) NOT NULL,
    opening BOOLEAN NOT NULL,
    INDEX idx_usage_segment_computer_start (computer_id, started_at),
    CONSTRAINT fk_usage_segment_session FOREIGN KEY (session_id) REFERENCES sessions(id),
    CONSTRAINT fk_usage_segment_computer FOREIGN KEY (computer_id) REFERENCES computers(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
