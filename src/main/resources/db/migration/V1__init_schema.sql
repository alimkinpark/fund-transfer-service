-- =============================================================================
-- fund-transfer-service schema
-- =============================================================================

CREATE TABLE customers (
    id           BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    full_name    VARCHAR(120) NOT NULL,
    email        VARCHAR(160) NOT NULL,
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uq_customers_email UNIQUE (email)
);

CREATE TABLE accounts (
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    customer_id     BIGINT         NOT NULL REFERENCES customers (id),
    account_number  VARCHAR(10)    NOT NULL,
    currency        CHAR(3)        NOT NULL,
    balance         NUMERIC(19, 2) NOT NULL DEFAULT 0,
    status          VARCHAR(16)    NOT NULL DEFAULT 'ACTIVE',
    created_at      TIMESTAMPTZ    NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ    NOT NULL DEFAULT now(),
    CONSTRAINT uq_accounts_account_number UNIQUE (account_number),
    CONSTRAINT chk_accounts_balance_non_negative CHECK (balance >= 0),
    CONSTRAINT chk_accounts_status CHECK (status IN ('ACTIVE', 'FROZEN', 'CLOSED'))
);

CREATE INDEX idx_accounts_customer_id ON accounts (customer_id);

CREATE TABLE transfers (
    id                       BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    reference_number         VARCHAR(32)    NOT NULL,
    idempotency_key          VARCHAR(64)    NOT NULL,
    request_hash             CHAR(64)       NOT NULL,
    api_key_id               VARCHAR(64)    NOT NULL,
    sender_account_id        BIGINT         NOT NULL REFERENCES accounts (id),
    recipient_account_id     BIGINT         NOT NULL REFERENCES accounts (id),
    sender_account_number    VARCHAR(10)    NOT NULL,
    recipient_account_number VARCHAR(10)    NOT NULL,
    amount                   NUMERIC(19, 2) NOT NULL,
    currency                 CHAR(3)        NOT NULL,
    description              VARCHAR(140),
    status                   VARCHAR(16)    NOT NULL DEFAULT 'COMPLETED',
    created_at               TIMESTAMPTZ    NOT NULL DEFAULT now(),
    CONSTRAINT uq_transfers_reference_number UNIQUE (reference_number),
    CONSTRAINT uq_transfers_idempotency_key UNIQUE (api_key_id, idempotency_key),
    CONSTRAINT chk_transfers_amount_positive CHECK (amount > 0),
    CONSTRAINT chk_transfers_distinct_accounts CHECK (sender_account_id <> recipient_account_id),
    CONSTRAINT chk_transfers_status CHECK (status IN ('COMPLETED'))
);

CREATE INDEX idx_transfers_sender_account_id ON transfers (sender_account_id);
CREATE INDEX idx_transfers_recipient_account_id ON transfers (recipient_account_id);
CREATE INDEX idx_transfers_created_at ON transfers (created_at);

-- Ledger of balance movements; one row per side of a transfer.
CREATE TABLE account_mutations (
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    transfer_id     BIGINT         NOT NULL REFERENCES transfers (id),
    account_id      BIGINT         NOT NULL REFERENCES accounts (id),
    entry_type      VARCHAR(8)     NOT NULL,
    amount          NUMERIC(19, 2) NOT NULL,
    balance_after   NUMERIC(19, 2) NOT NULL,
    created_at      TIMESTAMPTZ    NOT NULL DEFAULT now(),
    CONSTRAINT chk_account_mutations_entry_type CHECK (entry_type IN ('DEBIT', 'CREDIT')),
    CONSTRAINT chk_account_mutations_amount_positive CHECK (amount > 0)
);

CREATE INDEX idx_account_mutations_transfer_id ON account_mutations (transfer_id);
CREATE INDEX idx_account_mutations_account_id ON account_mutations (account_id);

-- =============================================================================
-- fn_transfer_funds
--
-- Atomically performs a transfer with idempotency.
-- Returns one row:
--   outcome = 'CREATED'  when a new transfer was booked
--   outcome = 'REPLAYED' when the same idempotency key + payload was seen before
--
-- Concurrency strategy:
--   1. pg_advisory_xact_lock on the idempotency key serializes concurrent requests
--      carrying the same key, so the second one observes the first one's result.
--   2. Both account rows are locked with SELECT ... FOR UPDATE in ascending id
--      order, preventing deadlocks between opposite-direction transfers.
--   3. The UNIQUE constraint on (api_key_id, idempotency_key) is the final safety net.
-- Idempotency keys are scoped per API client: two clients may use the same key
-- independently.
--
-- Errors are raised with custom SQLSTATEs that the application maps to HTTP errors:
--   RM404 ACCOUNT_NOT_FOUND, RM409 IDEMPOTENCY_KEY_REUSED,
--   RM422 SAME_ACCOUNT | ACCOUNT_NOT_ACTIVE | CURRENCY_NOT_SUPPORTED | INSUFFICIENT_FUNDS
-- =============================================================================
CREATE FUNCTION fn_transfer_funds(
    p_api_key_id      VARCHAR,
    p_idempotency_key VARCHAR,
    p_request_hash    VARCHAR,
    p_sender_number   VARCHAR,
    p_recipient_number VARCHAR,
    p_amount          NUMERIC,
    p_currency        VARCHAR,
    p_description     VARCHAR
) RETURNS TABLE (
    outcome                  VARCHAR,
    transfer_id              BIGINT,
    reference_number         VARCHAR,
    sender_account_number    VARCHAR,
    recipient_account_number VARCHAR,
    amount                   NUMERIC,
    currency                 VARCHAR,
    description              VARCHAR,
    status                   VARCHAR,
    created_at               TIMESTAMPTZ
)
LANGUAGE plpgsql
AS $$
DECLARE
    v_existing        transfers%ROWTYPE;
    v_sender          accounts%ROWTYPE;
    v_recipient       accounts%ROWTYPE;
    v_transfer_id     BIGINT;
    v_reference       VARCHAR(32);
    v_sender_after    NUMERIC(19, 2);
    v_recipient_after NUMERIC(19, 2);
BEGIN
    -- Serialize requests that share an idempotency key within the same API client.
    PERFORM pg_advisory_xact_lock(hashtextextended(p_api_key_id || ':' || p_idempotency_key, 0));

    SELECT * INTO v_existing
    FROM transfers t
    WHERE t.api_key_id = p_api_key_id
      AND t.idempotency_key = p_idempotency_key
    FOR UPDATE;

    IF FOUND THEN
        IF v_existing.request_hash <> p_request_hash THEN
            RAISE EXCEPTION 'IDEMPOTENCY_KEY_REUSED:Idempotency-Key was already used with a different request payload'
                USING ERRCODE = 'RM409';
        END IF;

        RETURN QUERY SELECT
            'REPLAYED'::VARCHAR,
            v_existing.id,
            v_existing.reference_number,
            v_existing.sender_account_number,
            v_existing.recipient_account_number,
            v_existing.amount,
            v_existing.currency::VARCHAR,
            v_existing.description,
            v_existing.status,
            v_existing.created_at;
        RETURN;
    END IF;

    IF p_sender_number = p_recipient_number THEN
        RAISE EXCEPTION 'SAME_ACCOUNT:Sender and recipient accounts must be different'
            USING ERRCODE = 'RM422';
    END IF;

    -- Lock both accounts in ascending id order to avoid deadlocks.
    PERFORM 1
    FROM accounts a
    WHERE a.account_number IN (p_sender_number, p_recipient_number)
    ORDER BY a.id
    FOR UPDATE;

    SELECT * INTO v_sender FROM accounts a WHERE a.account_number = p_sender_number;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'ACCOUNT_NOT_FOUND:Sender account not found'
            USING ERRCODE = 'RM404';
    END IF;

    SELECT * INTO v_recipient FROM accounts a WHERE a.account_number = p_recipient_number;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'ACCOUNT_NOT_FOUND:Recipient account not found'
            USING ERRCODE = 'RM404';
    END IF;

    IF v_sender.status <> 'ACTIVE' THEN
        RAISE EXCEPTION 'ACCOUNT_NOT_ACTIVE:Sender account is not active'
            USING ERRCODE = 'RM422';
    END IF;
    IF v_recipient.status <> 'ACTIVE' THEN
        RAISE EXCEPTION 'ACCOUNT_NOT_ACTIVE:Recipient account is not active'
            USING ERRCODE = 'RM422';
    END IF;

    IF v_sender.currency <> p_currency OR v_recipient.currency <> p_currency THEN
        RAISE EXCEPTION 'CURRENCY_NOT_SUPPORTED:Account currency does not match requested currency'
            USING ERRCODE = 'RM422';
    END IF;

    IF v_sender.balance < p_amount THEN
        RAISE EXCEPTION 'INSUFFICIENT_FUNDS:Insufficient balance in sender account'
            USING ERRCODE = 'RM422';
    END IF;

    v_sender_after    := v_sender.balance - p_amount;
    v_recipient_after := v_recipient.balance + p_amount;

    UPDATE accounts
    SET balance = v_sender_after, updated_at = now()
    WHERE id = v_sender.id;

    UPDATE accounts
    SET balance = v_recipient_after, updated_at = now()
    WHERE id = v_recipient.id;

    v_reference := 'TRF-' || to_char(clock_timestamp(), 'YYYYMMDD') || '-'
        || upper(substr(md5(random()::text || clock_timestamp()::text || p_idempotency_key), 1, 12));

    INSERT INTO transfers (
        reference_number, idempotency_key, request_hash, api_key_id,
        sender_account_id, recipient_account_id,
        sender_account_number, recipient_account_number,
        amount, currency, description, status
    ) VALUES (
        v_reference, p_idempotency_key, p_request_hash, p_api_key_id,
        v_sender.id, v_recipient.id,
        v_sender.account_number, v_recipient.account_number,
        p_amount, p_currency, p_description, 'COMPLETED'
    )
    RETURNING id INTO v_transfer_id;

    INSERT INTO account_mutations (transfer_id, account_id, entry_type, amount, balance_after)
    VALUES
        (v_transfer_id, v_sender.id, 'DEBIT', p_amount, v_sender_after),
        (v_transfer_id, v_recipient.id, 'CREDIT', p_amount, v_recipient_after);

    RETURN QUERY SELECT
        'CREATED'::VARCHAR,
        t.id,
        t.reference_number,
        t.sender_account_number,
        t.recipient_account_number,
        t.amount,
        t.currency::VARCHAR,
        t.description,
        t.status,
        t.created_at
    FROM transfers t
    WHERE t.id = v_transfer_id;
END;
$$;

COMMENT ON FUNCTION fn_transfer_funds(VARCHAR, VARCHAR, VARCHAR, VARCHAR, VARCHAR, NUMERIC, VARCHAR, VARCHAR)
    IS 'Atomically transfers funds between two customer accounts with idempotency.';
