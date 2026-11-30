ALTER TABLE accounts
    ADD COLUMN playtime_remainder DECIMAL(12, 2) NOT NULL DEFAULT 0;

ALTER TABLE sessions
    ADD COLUMN playtime_remainder DECIMAL(12, 2) NOT NULL DEFAULT 0;
