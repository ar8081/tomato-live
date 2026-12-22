# Domain Model & Data Architecture — Tomato Live

## 1. Glossary
- **Actor:** Authenticated user account (`CUSTOMER`, `RESTAURANT`, `RIDER`, or `ADMIN`). Riders carry `capacity` and `active_order_count`; restaurants/customers may carry default coordinates.
- **Order:** Customer food order belonging to one restaurant, priced in integer minor units (paise, `BIGINT`).
- **Payment:** Payment record tied 1:1 to an order, transitioned to `SUCCEEDED` only by a verified webhook.
- **DispatchOffer:** Time-bounded (30s) offer linking one `READY` order to one free online rider.
- **IdempotencyRecord:** Persisted `(customer_id, idempotency_key)` entry storing request SHA-256 hash and original order response.
- **DelayClassification:** Derived/persisted ops classification explaining why an order is delayed.

## 2. Order State Machine

| From | To | Allowed Roles | Preconditions / Side Effects |
|---|---|---|---|
| *(none)* | `PLACED` | `CUSTOMER` | Valid `Idempotency-Key`; creates `payments` row (`PENDING`). |
| `PLACED` | `ACCEPTED` | `RESTAURANT`, `ADMIN` | **`payment_status == SUCCEEDED`**, else `409 PAYMENT_REQUIRED`. |
| `ACCEPTED` | `READY` | `RESTAURANT`, `ADMIN` | **Publishes `orderId` to Redis Stream `stream:dispatch`** (never assigns inline). |
| `READY` | `PICKED_UP` | Assigned `RIDER`, `ADMIN` | Order has `assigned_rider_id`. Emits SSE event. |
| `PICKED_UP` | `DELIVERED` | Assigned `RIDER`, `ADMIN` | Decrements rider `active_order_count` (floor 0) inside transaction. Emits SSE event & closes stream. |
| `PLACED`, `ACCEPTED`, `READY` | `CANCELLED` | Owning `CUSTOMER`, `RESTAURANT`, `ADMIN` | If rider was already assigned, expires/cancels active offer and decrements rider `active_order_count`. |
| `PICKED_UP`, `DELIVERED`, `CANCELLED` | *any* | *(none)* | Rejected with `409 INVALID_STATE_TRANSITION`. |

Every transition inserts an immutable row into `order_status_history`.

## 3. PostgreSQL Schema Design (Flyway-Managed, UTC `timestamptz`)

### `actors`
- `id UUID PK`
- `email TEXT UNIQUE NOT NULL`
- `password_hash TEXT NOT NULL`
- `role TEXT NOT NULL CHECK (role IN ('CUSTOMER','RESTAURANT','RIDER','ADMIN'))`
- `display_name TEXT NOT NULL`
- `capacity INT NOT NULL DEFAULT 0 CHECK (capacity >= 0)`
- `active_order_count INT NOT NULL DEFAULT 0 CHECK (active_order_count >= 0 AND active_order_count <= capacity)` *(for riders; admins/customers/restaurants have `capacity=0, active_order_count=0`)*
- `home_lat DOUBLE PRECISION`, `home_lng DOUBLE PRECISION`
- `is_online BOOLEAN NOT NULL DEFAULT FALSE`
- `created_at TIMESTAMPTZ NOT NULL DEFAULT now()`

### `orders`
- `id UUID PK`
- `customer_id UUID NOT NULL REFERENCES actors(id)`
- `restaurant_id UUID NOT NULL REFERENCES actors(id)`
- `assigned_rider_id UUID NULL REFERENCES actors(id)`
- `status TEXT NOT NULL CHECK (status IN ('PLACED','ACCEPTED','READY','PICKED_UP','DELIVERED','CANCELLED'))`
- `payment_status TEXT NOT NULL DEFAULT 'PENDING' CHECK (payment_status IN ('PENDING','SUCCEEDED','FAILED'))`
- `total_minor BIGINT NOT NULL CHECK (total_minor >= 0)` *(paise, INR)*
- `items_json JSONB NOT NULL`
- `restaurant_lat DOUBLE PRECISION NOT NULL`, `restaurant_lng DOUBLE PRECISION NOT NULL`
- `delivery_lat DOUBLE PRECISION NOT NULL`, `delivery_lng DOUBLE PRECISION NOT NULL`
- `created_at TIMESTAMPTZ NOT NULL DEFAULT now()`
- `updated_at TIMESTAMPTZ NOT NULL DEFAULT now()`
- `ready_at TIMESTAMPTZ NULL`, `picked_up_at TIMESTAMPTZ NULL`, `delivered_at TIMESTAMPTZ NULL`

### `order_status_history`
- `id BIGSERIAL PK`
- `order_id UUID NOT NULL REFERENCES orders(id)`
- `from_status TEXT NULL`, `to_status TEXT NOT NULL`
- `changed_by_actor_id UUID NULL REFERENCES actors(id)`
- `reason TEXT NULL`
- `created_at TIMESTAMPTZ NOT NULL DEFAULT now()`
- Index: `(order_id, created_at)`

### `payments`
- `id UUID PK`
- `order_id UUID UNIQUE NOT NULL REFERENCES orders(id)`
- `amount_minor BIGINT NOT NULL CHECK (amount_minor >= 0)`
- `status TEXT NOT NULL CHECK (status IN ('PENDING','SUCCEEDED','FAILED'))`
- `provider_event_id TEXT NULL`
- `updated_at TIMESTAMPTZ NOT NULL DEFAULT now()`

### `payment_webhook_events`
- `event_id TEXT PK` *(deduplication key from webhook body `id`)*
- `event_type TEXT NOT NULL`
- `order_id UUID NULL REFERENCES orders(id)`
- `processed_at TIMESTAMPTZ NOT NULL DEFAULT now()`

### `idempotency_keys`
- `id BIGSERIAL PK`
- `customer_id UUID NOT NULL REFERENCES actors(id)`
- `idempotency_key TEXT NOT NULL`
- `request_hash TEXT NOT NULL` *(SHA-256 hex of canonical request payload)*
- `order_id UUID NOT NULL REFERENCES orders(id)`
- `created_at TIMESTAMPTZ NOT NULL DEFAULT now()`
- Constraint: `UNIQUE (customer_id, idempotency_key)`

### `dispatch_offers`
- `id UUID PK`
- `order_id UUID NOT NULL REFERENCES orders(id)`
- `rider_id UUID NOT NULL REFERENCES actors(id)`
- `status TEXT NOT NULL CHECK (status IN ('PENDING','ACCEPTED','EXPIRED','REJECTED','CANCELLED'))`
- `attempt_number INT NOT NULL`
- `expires_at TIMESTAMPTZ NOT NULL`
- `created_at TIMESTAMPTZ NOT NULL DEFAULT now()`
- `responded_at TIMESTAMPTZ NULL`
- **Partial Unique Index (1 active offer per order):**
  `CREATE UNIQUE INDEX uq_dispatch_one_pending_per_order ON dispatch_offers(order_id) WHERE status = 'PENDING';`
- **Partial Unique Index (DB-level zero double assignment):**
  `CREATE UNIQUE INDEX uq_dispatch_one_accepted_per_order ON dispatch_offers(order_id) WHERE status = 'ACCEPTED';`
- Index: `(rider_id, status, expires_at)` for fast `GET /api/riders/{id}/offers` (must always filter `status = 'PENDING' AND expires_at > now()` using PostgreSQL clock so expired offers never leak before the sweeper ticks) and timeout sweeper `(status, expires_at)`.

### `delay_classifications`
- `id BIGSERIAL PK`
- `order_id UUID NOT NULL REFERENCES orders(id)`
- `delay_reason TEXT NOT NULL CHECK (delay_reason IN ('NONE','PAYMENT_PENDING','RESTAURANT_PREP_DELAY','NO_RIDER_AVAILABLE','DISPATCH_TIMEOUT_RETRY','RIDER_OFFLINE','TRAFFIC_OR_DISTANCE'))`
- `evidence_json JSONB NOT NULL`
- `created_at TIMESTAMPTZ NOT NULL DEFAULT now()`

## 4. Redis Key Schema
| Key Pattern | Type | Purpose |
|---|---|---|
| `riders:geo` | GEO (ZSET) | Active rider coordinates (`GEOADD riders:geo lng lat riderId`, `GEOSEARCH` radii `3→6→10 km`). |
| `riders:last_seen` | ZSET | Score = Unix epoch ms of last ping; riders `< now - 60_000` are offline. |
| `stream:dispatch` | Stream | Async dispatch jobs (`orderId`, `attempt`). Consumed by group `dispatch-group`. |
| `order:events:<orderId>` | Pub/Sub | Real-time JSON events (`snapshot`, `status_updated`, `rider_assigned`, `rider_location`) fanned out to SSE listeners. |
| `ratelimit:<scope>:<id>` | String / ZSET | Sliding-window or token-bucket counter with TTL (bonus feature). |

## 5. Exact Concurrency SQL Protocol (`acceptOffer`)
All steps run inside **one PostgreSQL transaction** with deterministic lock order (`dispatch_offers` → `orders` → `actors`) to eliminate deadlocks:

```sql
-- 1. Lock offer row and verify ownership, status, and DB-clock expiry
SELECT id, order_id, rider_id, status, expires_at, (expires_at > now()) AS is_fresh
FROM dispatch_offers
WHERE id = :offerId
FOR UPDATE;
-- Reject: rider mismatch -> 403 FORBIDDEN; status != 'PENDING' -> 409 OFFER_NOT_PENDING;
--         NOT is_fresh -> 409 OFFER_EXPIRED (using PostgreSQL now(), never app clock!)

-- 2. Lock order row and verify still READY and unassigned
SELECT id, status, assigned_rider_id
FROM orders
WHERE id = :orderId
FOR UPDATE;
-- Reject: status != 'READY' -> 409 INVALID_STATE_TRANSITION;
--         assigned_rider_id IS NOT NULL -> 409 ORDER_ALREADY_ASSIGNED

-- 3. Lock rider row and verify capacity atomically
SELECT id, capacity, active_order_count
FROM actors
WHERE id = :riderId
FOR UPDATE;
-- Reject: active_order_count >= capacity -> 409 CAPACITY_EXCEEDED

-- 4. Apply atomic mutations (guarded by partial unique index uq_dispatch_one_accepted_per_order)
UPDATE dispatch_offers SET status = 'ACCEPTED', responded_at = now() WHERE id = :offerId;
UPDATE orders SET assigned_rider_id = :riderId, updated_at = now() WHERE id = :orderId;
UPDATE actors SET active_order_count = active_order_count + 1 WHERE id = :riderId;
-- 5. After commit: publish rider_assigned event to Redis Pub/Sub channel order:events:<orderId>
```

> **Deadlock safety:** Every transaction mutating order + rider state acquires locks in the consistent order `dispatch_offers` → `orders` → `actors`.
