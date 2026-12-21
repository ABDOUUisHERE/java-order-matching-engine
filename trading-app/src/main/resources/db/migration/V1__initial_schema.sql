-- Instruments
CREATE TABLE instruments (
    id              BIGSERIAL PRIMARY KEY,
    symbol          VARCHAR(32) NOT NULL UNIQUE,
    tick_size       BIGINT NOT NULL CHECK (tick_size > 0),
    lot_size        BIGINT NOT NULL CHECK (lot_size > 0),
    min_price       BIGINT NOT NULL CHECK (min_price > 0),
    max_price       BIGINT NOT NULL CHECK (max_price >= min_price),
    min_quantity    BIGINT NOT NULL CHECK (min_quantity > 0),
    max_quantity    BIGINT NOT NULL CHECK (max_quantity >= min_quantity),
    active          BOOLEAN NOT NULL DEFAULT TRUE,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

-- Commands (order and cancel requests)
CREATE TABLE commands (
    id              BIGSERIAL PRIMARY KEY,
    owner           VARCHAR(64) NOT NULL,
    request_id      VARCHAR(128) NOT NULL,
    symbol          VARCHAR(32) NOT NULL,
    command_type    VARCHAR(16) NOT NULL,
    side            VARCHAR(4),
    order_type      VARCHAR(8),
    price           BIGINT,
    quantity        BIGINT,
    cancel_order_id BIGINT,
    sequence_number BIGINT NOT NULL,
    status          VARCHAR(32) NOT NULL,
    result_json     TEXT,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    UNIQUE (owner, request_id),
    UNIQUE (symbol, sequence_number)
);

CREATE INDEX idx_commands_owner_created ON commands (owner, created_at DESC);

-- Orders
CREATE TABLE orders (
    id                  BIGSERIAL PRIMARY KEY,
    owner               VARCHAR(64) NOT NULL,
    symbol              VARCHAR(32) NOT NULL,
    side                VARCHAR(4) NOT NULL,
    order_type          VARCHAR(8) NOT NULL,
    price               BIGINT,
    initial_quantity    BIGINT NOT NULL,
    filled_quantity     BIGINT NOT NULL DEFAULT 0,
    cancelled_quantity  BIGINT NOT NULL DEFAULT 0,
    expired_quantity    BIGINT NOT NULL DEFAULT 0,
    status              VARCHAR(20) NOT NULL,
    termination_reason  VARCHAR(32),
    sequence_number     BIGINT NOT NULL,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_quantity CHECK (initial_quantity = filled_quantity + cancelled_quantity + expired_quantity + (initial_quantity - filled_quantity - cancelled_quantity - expired_quantity))
);

CREATE INDEX idx_orders_owner_status ON orders (owner, status);
CREATE INDEX idx_orders_symbol_sequence ON orders (symbol, sequence_number);

-- Trades
CREATE TABLE trades (
    id              BIGSERIAL PRIMARY KEY,
    symbol          VARCHAR(32) NOT NULL,
    sequence_number BIGINT NOT NULL,
    trade_index     INT NOT NULL DEFAULT 0,
    maker_order_id  BIGINT NOT NULL REFERENCES orders(id),
    taker_order_id  BIGINT NOT NULL REFERENCES orders(id),
    price           BIGINT NOT NULL CHECK (price > 0),
    quantity        BIGINT NOT NULL CHECK (quantity > 0),
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    UNIQUE (symbol, sequence_number, trade_index)
);

CREATE INDEX idx_trades_symbol_created ON trades (symbol, created_at DESC);

-- Outbox for event publishing
CREATE TABLE outbox (
    id              BIGSERIAL PRIMARY KEY,
    event_id        UUID NOT NULL UNIQUE DEFAULT gen_random_uuid(),
    symbol          VARCHAR(32) NOT NULL,
    version         BIGINT NOT NULL,
    event_type      VARCHAR(32) NOT NULL,
    payload         TEXT NOT NULL,
    sent            BOOLEAN NOT NULL DEFAULT FALSE,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_outbox_unsent ON outbox (created_at) WHERE NOT sent;

-- Insert demo instruments
INSERT INTO instruments (symbol, tick_size, lot_size, min_price, max_price, min_quantity, max_quantity, active)
VALUES
    ('ALPHA-USD', 1, 1, 1, 1000000, 1, 1000000, TRUE),
    ('BETA-USD', 1, 1, 1, 1000000, 1, 1000000, TRUE);
