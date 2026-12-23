-- Tomato Live V1 Initial Schema (UTC timestamptz, integer minor units in paise)

CREATE TABLE actors (
    id UUID PRIMARY KEY,
    email TEXT UNIQUE NOT NULL,
    password_hash TEXT NOT NULL,
    role TEXT NOT NULL CHECK (role IN ('CUSTOMER', 'RESTAURANT', 'RIDER', 'ADMIN')),
    display_name TEXT NOT NULL,
    capacity INT NOT NULL DEFAULT 0 CHECK (capacity >= 0),
    active_order_count INT NOT NULL DEFAULT 0 CHECK (active_order_count >= 0 AND active_order_count <= capacity),
    home_lat DOUBLE PRECISION,
    home_lng DOUBLE PRECISION,
    is_online BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE orders (
    id UUID PRIMARY KEY,
    customer_id UUID NOT NULL REFERENCES actors(id),
    restaurant_id UUID NOT NULL REFERENCES actors(id),
    assigned_rider_id UUID NULL REFERENCES actors(id),
    status TEXT NOT NULL CHECK (status IN ('PLACED', 'ACCEPTED', 'READY', 'PICKED_UP', 'DELIVERED', 'CANCELLED')),
    payment_status TEXT NOT NULL DEFAULT 'PENDING' CHECK (payment_status IN ('PENDING', 'SUCCEEDED', 'FAILED')),
    total_minor BIGINT NOT NULL CHECK (total_minor >= 0),
    items_json JSONB NOT NULL,
    restaurant_lat DOUBLE PRECISION NOT NULL,
    restaurant_lng DOUBLE PRECISION NOT NULL,
    delivery_lat DOUBLE PRECISION NOT NULL,
    delivery_lng DOUBLE PRECISION NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    ready_at TIMESTAMPTZ NULL,
    picked_up_at TIMESTAMPTZ NULL,
    delivered_at TIMESTAMPTZ NULL
);

CREATE INDEX idx_orders_customer_id ON orders(customer_id);
CREATE INDEX idx_orders_restaurant_id ON orders(restaurant_id);
CREATE INDEX idx_orders_assigned_rider_id ON orders(assigned_rider_id);
CREATE INDEX idx_orders_status ON orders(status);

CREATE TABLE order_status_history (
    id BIGSERIAL PRIMARY KEY,
    order_id UUID NOT NULL REFERENCES orders(id),
    from_status TEXT NULL,
    to_status TEXT NOT NULL,
    changed_by_actor_id UUID NULL REFERENCES actors(id),
    reason TEXT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX idx_order_status_history_order_created ON order_status_history(order_id, created_at);

CREATE TABLE payments (
    id UUID PRIMARY KEY,
    order_id UUID UNIQUE NOT NULL REFERENCES orders(id),
    amount_minor BIGINT NOT NULL CHECK (amount_minor >= 0),
    status TEXT NOT NULL CHECK (status IN ('PENDING', 'SUCCEEDED', 'FAILED')),
    provider_event_id TEXT NULL,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE payment_webhook_events (
    event_id TEXT PRIMARY KEY,
    event_type TEXT NOT NULL,
    order_id UUID NULL REFERENCES orders(id),
    processed_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE idempotency_keys (
    id BIGSERIAL PRIMARY KEY,
    customer_id UUID NOT NULL REFERENCES actors(id),
    idempotency_key TEXT NOT NULL,
    request_hash TEXT NOT NULL,
    order_id UUID NOT NULL REFERENCES orders(id),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_idempotency_customer_key UNIQUE (customer_id, idempotency_key)
);

CREATE TABLE dispatch_offers (
    id UUID PRIMARY KEY,
    order_id UUID NOT NULL REFERENCES orders(id),
    rider_id UUID NOT NULL REFERENCES actors(id),
    status TEXT NOT NULL CHECK (status IN ('PENDING', 'ACCEPTED', 'EXPIRED', 'REJECTED', 'CANCELLED')),
    attempt_number INT NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    responded_at TIMESTAMPTZ NULL
);

-- At most one active PENDING offer per order (guards parallel dispatch workers)
CREATE UNIQUE INDEX uq_dispatch_one_pending_per_order
    ON dispatch_offers(order_id)
    WHERE status = 'PENDING';

-- DB-level zero double assignment guarantee
CREATE UNIQUE INDEX uq_dispatch_one_accepted_per_order
    ON dispatch_offers(order_id)
    WHERE status = 'ACCEPTED';

-- Fast GET /api/riders/{id}/offers lookup & timeout sweeper scan
CREATE INDEX idx_dispatch_offers_rider_status_expires
    ON dispatch_offers(rider_id, status, expires_at);

CREATE INDEX idx_dispatch_offers_status_expires
    ON dispatch_offers(status, expires_at);

CREATE TABLE delay_classifications (
    id BIGSERIAL PRIMARY KEY,
    order_id UUID NOT NULL REFERENCES orders(id),
    delay_reason TEXT NOT NULL CHECK (delay_reason IN (
        'NONE',
        'PAYMENT_PENDING',
        'RESTAURANT_PREP_DELAY',
        'NO_RIDER_AVAILABLE',
        'DISPATCH_TIMEOUT_RETRY',
        'RIDER_OFFLINE',
        'TRAFFIC_OR_DISTANCE'
    )),
    evidence_json JSONB NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX idx_delay_classifications_order_id ON delay_classifications(order_id);
