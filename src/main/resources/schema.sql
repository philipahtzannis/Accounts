-- Run at every startup; IF NOT EXISTS keeps existing data.

CREATE TABLE IF NOT EXISTS accounts (
    id          BIGINT AUTO_INCREMENT PRIMARY KEY,
    owner       VARCHAR(255)             NOT NULL,
    balance     DECIMAL(19, 2)           NOT NULL CHECK (balance >= 0),  -- no credit
    created_at  TIMESTAMP WITH TIME ZONE NOT NULL
);

-- Databases made before the rename have this table as "transactions": rename it and its
-- indexes, keeping the rows. Does nothing on new databases or once renamed.
ALTER TABLE IF EXISTS transactions RENAME TO transfers;
ALTER INDEX IF EXISTS idx_transactions_from RENAME TO idx_transfers_from;
ALTER INDEX IF EXISTS idx_transactions_to RENAME TO idx_transfers_to;

-- One row per TRANSFER call, successful or not.
-- No foreign keys: a failed call may name accounts that don't exist, or none at all.
CREATE TABLE IF NOT EXISTS transfers (
    id               BIGINT AUTO_INCREMENT PRIMARY KEY,
    from_account_id  BIGINT,                           -- NULL if missing from the request
    to_account_id    BIGINT,                           -- NULL if missing from the request
    amount           DOUBLE PRECISION,                 -- as requested; NULL if missing
    result           VARCHAR(10)              NOT NULL CHECK (result IN ('SUCCESS', 'FAILED')),
    http_status      INT                      NOT NULL,
    message          VARCHAR(1000),                    -- why it failed; NULL on success
    created_at       TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_transfers_from ON transfers (from_account_id);
CREATE INDEX IF NOT EXISTS idx_transfers_to   ON transfers (to_account_id);
