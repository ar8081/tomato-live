# Architecture — Tomato Live

Tomato Live is a **Java 21 + Spring Boot 3.4 modular monolith** backed by **PostgreSQL 16** (source of truth) and **Redis 7** (GEO index, offline ZSET, async dispatch Streams, Pub/Sub fanout, and rate limiting).

## System Flow

```mermaid
flowchart LR
    Client["Customer / Restaurant / Rider"] -->|HTTPS + JWT| API["Spring Boot Modular Monolith"]
    Pay["Payment Provider"] -->|Signed HMAC Webhook| API

    API -->|ACID Orders, Offers, Idempotency| PG["PostgreSQL 16"]
    API -->|GEOADD / ZADD last_seen| RGeo["Redis GEO & ZSET"]
    API -->|XADD stream:dispatch on READY| RStream["Redis Streams"]

    RStream -->|Consumer Group| Worker["Async Dispatch Worker"]
    Worker -->|GEOSEARCH 3->6->10km| RGeo
    Worker -->|Insert PENDING Offer 30s| PG

    Worker -->|Timeout Sweeper| PG
    Client -->|POST accept offer| API
    API -->|Row Locks + Partial Unique Index| PG

    API -->|Publish Updates| RPub["Redis Pub/Sub"]
    RGeo -.->|Active Order Ping| RPub
    RPub -->|SSE text/event-stream| Client

    API -->|Grounded Tool Calls| Support["AI Support Module"]
    Support --> PG
    Support --> RGeo
```

## Module Boundaries
Eight packages under `com.tomato.*` communicate via narrow service interfaces/DTO records (no cross-module JPA entity references):
- `common` → Error envelope, global exception handler, OpenAPI `/docs`, rate limiter
- `identity` → JWT auth, RBAC, actors, `POST /api/eval/actors`
- `order` → Order CRUD, `Idempotency-Key`, state machine, `order_status_history`
- `payment` → Raw-body HMAC-SHA256 verification, replay window, event dedup
- `location` → Redis GEO pings, 60s offline ZSET, nearest-rider search
- `dispatch` → Redis Streams consumer, offer creation, 30s timeout sweeper, locked accept
- `tracking` → Redis Pub/Sub → `SseEmitter` gateway, Haversine ETA
- `support` → `POST /api/support/ask`, pluggable `LlmClient`, grounded tools, delay classifier

## Data Model & Redis Keys Summary
Full DDL and state-transition rules live in [docs/domain-model.md](docs/domain-model.md).

### PostgreSQL 16 (Flyway-Managed, UTC `timestamptz`, Integer Paise)
| Table | Purpose & Key Invariant |
|---|---|
| `actors` | Users (`CUSTOMER`, `RESTAURANT`, `RIDER`, `ADMIN`), rider `capacity` and `active_order_count` (`0 <= active <= capacity`). |
| `orders` | Order lifecycle, `payment_status`, `total_minor`, `assigned_rider_id`, pickup/delivery coordinates. |
| `order_status_history` | Immutable transition audit log powering AI support & delay analysis. |
| `payments` | 1:1 payment record per order gated to `SUCCEEDED` by verified webhook. |
| `payment_webhook_events` | `event_id` PK ensuring idempotent webhook deduplication. |
| `idempotency_keys` | `UNIQUE(customer_id, idempotency_key)` + SHA-256 request hash preventing duplicate orders. |
| `dispatch_offers` | 30s time-bounded offers with partial unique indexes: max 1 `PENDING` and max 1 `ACCEPTED` per order. |
| `delay_classifications` | Recorded ops delay reasons (`NONE`, `PAYMENT_PENDING`, `RESTAURANT_PREP_DELAY`, `NO_RIDER_AVAILABLE`, `DISPATCH_TIMEOUT_RETRY`, `RIDER_OFFLINE`, `TRAFFIC_OR_DISTANCE`). |

### Redis 7
| Key Pattern | Type | Purpose |
|---|---|---|
| `riders:geo` | GEO | Live rider coordinates (`GEOADD`, `GEOSEARCH` radii `3→6→10 km`). |
| `riders:last_seen` | ZSET | Last ping epoch ms; riders silent >60s are excluded as offline. |
| `stream:dispatch` | Stream | Async dispatch jobs consumed by `dispatch-group`. |
| `order:events:<orderId>` | Pub/Sub | Live status/location events fanned out to SSE clients. |
| `ratelimit:<scope>:<id>` | String / ZSET | Sliding-window / token-bucket counter with TTL (bonus). |

## Dispatch Concurrency & Zero Double Assignment
1. **Decoupled trigger:** `ACCEPTED → READY` emits an event to `stream:dispatch` — no rider assignment happens inside the HTTP request thread.
2. **One active offer per order:** Partial unique index `uq_dispatch_one_pending_per_order` prevents parallel workers from creating duplicate offers.
3. **Locked accept transaction:** Acquires `SELECT ... FOR UPDATE` locks in fixed order (`dispatch_offers` → `orders` → `actors`) to avoid deadlocks.
4. **DB-clock expiry check:** Checks `expires_at > now()` using PostgreSQL `now()`, rejecting late accepts with `409 OFFER_EXPIRED`.
5. **Capacity invariant:** Checks and increments `active_order_count < capacity` atomically in the same transaction.
6. **Safety net:** Partial unique index `uq_dispatch_one_accepted_per_order` guarantees at most one `ACCEPTED` offer per order even if application checks ever regressed.

## Key Trade-offs & Next Steps at 10× Scale
- **Modular monolith vs microservices:** Chosen for atomic cross-table transactions and walkthrough clarity; dispatch worker and SSE gateway can split out cleanly later.
- **Redis GEO vs PostGIS:** Keeps 5-second rider pings in memory with O(log N) lookup and zero Postgres WAL bloat; next step at 10× scale is sharding `riders:geo` by city zone/geohash.
- **SSE vs WebSockets:** Unidirectional tracking matches customer needs with simple HTTPS/proxy support and clean reconnects.
- **Grounded fallback AI:** Keeps `POST /api/support/ask` strictly truthful and testable even without external LLM keys.
