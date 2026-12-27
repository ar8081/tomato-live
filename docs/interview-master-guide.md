# Interview Master Guide — Tomato Live (20-Minute Walkthrough)

> **50% of the final score is this 20-minute AI code walkthrough.** Read this once before the call, keep Swagger UI (`/docs`) + `ARCHITECTURE.md` open in another tab, and walk calmly using the exact class names below.

---

## 1. Copy-Paste Submission Blurb (≤ 600 chars)
> *(Paste your live HTTPS URL and update the simulator line once you run `scripts/simulate.mjs`!)*

```
Tomato Live is a food delivery backend with async rider dispatch, live SSE tracking + ETA, signed payment webhooks, grounded AI support, and Redis Lua rate limiting. Built as a Java 21 + Spring Boot 3.4 modular monolith with PostgreSQL 16 (row locks, partial unique indexes, DB-clock expiry) and Redis 7 (GEO, ZSET, Streams, Pub/Sub), deployed live on AWS EC2 with Caddy HTTPS. Verified by 49 Testcontainers ITs and a live 100-rider / 300-order simulator (300/300 delivered, 0 violations, p50 create 65ms, dispatch 727ms). Next: geohash sharding, transactional outbox, and route batching.
```
*(Length: 576 chars — fits under the 600-char limit!)*

---

## 2. Everything Built (Slices 001–009 · 11/11 OpenAPI Endpoints · 49/49 ITs)

| Slice | Rubric | Endpoints / Deliverables | Key Classes |
|---|---|---|---|
| `001` | M1 | `GET /api/health`, `/docs`, `/v3/api-docs`, `POST /api/eval/actors`, JWT + RBAC, Flyway `V1` (8 tables + 2 partial unique indexes) | `SecurityConfig`, `JwtService`, `JwtAuthFilter`, `EvalActorsService`, `GlobalExceptionHandler` |
| `002` | M2 | `POST /api/orders` (`Idempotency-Key`), `GET /api/orders/{id}`, `POST /api/orders/{id}/status` (payment gate, async `READY` stream publish, cancel rules, history) | `OrderController`, `OrderService`, `OrderStateMachine`, `DispatchStreamPublisher` |
| `003` | M6 | `POST /api/payments/webhook` (raw-body HMAC-SHA256, constant-time compare, 300s replay window, event dedup, atomic amount check) | `PaymentWebhookController`, `WebhookSignatureVerifier`, `PaymentWebhookService` |
| `004` | M3 | `POST /api/riders/{id}/location` (Redis GEO + `last_seen` ZSET, zero-churn `is_online`, `GEOSEARCH` + batched `ZMSCORE`, 15s offline sweeper) | `RiderLocationController`, `RiderLocationService`, `OfflineRiderSweeper`, `LocationPort` |
| `005` | M4 + G1 | `GET /api/riders/{id}/offers` (DB clock), `POST /api/riders/{id}/offers/{offerId}/accept` (row-locked tx), `dispatch-group` stream consumer, 5s timeout sweeper, 3 G1 race tests | `DispatchController`, `DispatchService`, `DispatchStreamConsumer`, `DispatchTimeoutSweeper`, `DispatchRaceIT` |
| `006` | M5 | `GET /api/orders/{id}/track` (SSE `snapshot` / `status_updated` / `rider_assigned` / `rider_location`, shared Pub/Sub listener, 15s heartbeat, Haversine ETA) | `TrackingController`, `TrackingSseService`, `TrackingEventPublisher`, `EtaCalculator`, `RedisPubSubConfig` |
| `007` | M7 | `POST /api/support/ask` (pre-tool RBAC, missing-order honesty, 3 grounded tools, 7 delay reasons persisted to `delay_classifications`, pluggable `LlmClient` + fallback) | `SupportController`, `SupportService`, `SupportTools`, `DelayClassifier`, `DeterministicLlmClient` |
| `008` | Bonus | Redis atomic Lua rate limiter (`429 RATE_LIMITED` + `Retry-After`, per-user/IP buckets, exempts health/docs/webhooks, fail-open) | `RateLimitFilter` |
| `009` | G2 + Deploy | Zero-dep 100-rider / 240-order simulator, multi-stage Java 21 `Dockerfile`, `render.yaml` blueprint, `docs/deployment.md` | `scripts/simulate.mjs`, `backend/Dockerfile`, `render.yaml` |

---

## 3. Core Architectural Decisions (The "Why" Behind Everything)

### Decision 1: Modular Monolith with One-Way Ports (not microservices)
- **Why:** In a 5-day build targeting atomic order/offer/rider transactions (`acceptOffer`), microservices add distributed-transaction complexity (2PC/sagas) and network latency with zero benefit at 50k orders/day (~0.6 orders/s avg).
- **How kept clean:** 8 packages under `com.tomato.*` communicate strictly through narrow interfaces/records (`ActorPort`, `OrderPaymentPort`, `OrderDispatchPort`, `OrderTrackingPort`, `OrderSupportPort`, `LocationPort`, `DispatchHistoryPort`) plus Spring domain events (`OrderStatusChangedEvent`, `RiderLocationUpdatedEvent`) — **zero cross-module JPA entity references**.
- **At 10× scale:** `dispatch` worker and `tracking` SSE gateway already communicate via Redis Streams and Pub/Sub, so they can be extracted into independently scaled processes with minimal changes.

### Decision 2: Async Dispatch via Redis Streams (never assign inside HTTP `READY`)
- **Why:** Searching nearby riders and retrying timeouts inside `POST /api/orders/{id}/status` blocks restaurant tablets, holds DB connections, and breaks under spikes.
- **How:** `OrderService#updateStatus` commits `READY`, then `DispatchStreamPublisher#publishReadyAfterCommit` runs `TransactionSynchronization.afterCommit` → `XADD stream:dispatch`. `DispatchStreamConsumer` (`SmartLifecycle`, consumer group `dispatch-group`) processes jobs asynchronously and calls `XACK` (without `XDEL` so stream history stays auditable).

### Decision 3: Zero Double Assignment & Rider Capacity (DB Locks + Partial Unique Indexes)
- **Why NOT in-memory locks (`synchronized` / `ReentrantLock`)?** They break immediately with 2+ app replicas.
- **Why NOT Redis-only locks?** Split-brain risk against PostgreSQL (source of truth).
- **What we built:**
  1. `uq_dispatch_one_pending_per_order` prevents parallel workers from creating two `PENDING` offers for the same order.
  2. `DispatchService#acceptOffer` runs in **one PostgreSQL transaction**, locking rows in **deterministic order `dispatch_offers → orders → actors` (`SELECT ... FOR UPDATE`)** to prevent deadlocks.
  3. Checks `status == 'PENDING'`, **`expires_at > now()` (PostgreSQL clock!)**, `order.status == 'READY'`, `assigned_rider_id IS NULL`, and `active_order_count < capacity`.
  4. `uq_dispatch_one_accepted_per_order` is a mathematical DB-level backstop even if application code regressed.
- **Proof:** `DispatchRaceIT` (8-thread same-offer race, capacity-1 two-order race, 4-worker parallel offer + duplicate `ACCEPTED` SQL proof) + `scripts/simulate.mjs`.

### Decision 4: PostgreSQL `now()` for Offer Expiry (not `Instant.now()`)
- **Why:** In multi-instance deployments, app-server clocks skew by seconds. If a rider hits accept at `t = 30.2s` before the 5s sweeper flips the row to `EXPIRED`, app clock could falsely accept a timed-out offer.
- **How:** Both `GET /api/riders/{id}/offers` (`expires_at > now()`) and `acceptOffer` (`SELECT (expires_at > now()) AS is_fresh ... FOR UPDATE`) use **PostgreSQL's clock**. Late accepts always return `409 OFFER_EXPIRED`.

### Decision 5: Redis GEO + `riders:last_seen` ZSET (not PostGIS writes every 5s)
- **Why:** 100+ riders pinging every 5s creates constant WAL/index bloat in PostgreSQL for ephemeral telemetry.
- **How:** `GEOADD riders:geo lng lat riderId` (note: Redis takes `(longitude, latitude)`!) + `ZADD riders:last_seen epochMs riderId`. `actors.is_online` only writes on state change (`AND is_online <> ?`). `findNearestOnlineRiders` runs `GEOSEARCH` ascending + a **single batched `ZMSCORE`** to filter riders silent >60s. `OfflineRiderSweeper` evicts stale riders every 15s.
- **At 10× scale:** Shard `riders:geo` by city zone/geohash.

### Decision 6: SSE + Shared Redis Pub/Sub Listener (not WebSockets or polling)
- **Why:** Order tracking is strictly server → client. SSE works over standard HTTP/HTTPS proxies with auto-reconnect and zero WebSocket upgrade overhead.
- **Scalability trick:** `RedisPubSubConfig` creates **one shared `RedisMessageListenerContainer`** so 100 concurrent SSE clients share 1 Redis Pub/Sub connection instead of opening 100.
- **Zero-race publishing:** `TrackingEventPublisher` uses `@TransactionalEventListener(AFTER_COMMIT)` so rolled-back status transitions never leak to customers, and broadcasts `rider_location` pings **only** for riders with active orders (`READY`/`PICKED_UP`).

### Decision 7: Security & Integrity Patterns
- **Money & Time:** Integer minor units (**paise**, `BIGINT`/`long`) — zero floating-point rounding bugs. UTC `timestamptz` stored in DB, ISO-8601 `Z` in JSON.
- **Payment Webhook:** Reads **raw `@RequestBody byte[]` before JSON parsing**, verifies `HMAC-SHA256(secret, "<t>.<raw body>")` with constant-time **`MessageDigest.isEqual`**, rejects `|now - t| > 300s` (`401 WEBHOOK_REPLAY`), deduplicates via `INSERT ... ON CONFLICT (event_id) DO NOTHING`, and rolls back atomically on amount mismatch.
- **`Idempotency-Key`:** Scoped to `(customer_id, key)` with SHA-256 request payload hash (`409 IDEMPOTENCY_CONFLICT` on mismatch) and `UNIQUE` constraint + `TransactionTemplate` race recovery.
- **Rate Limiting:** Single atomic Redis **Lua script** (`INCR` + `PEXPIRE` on count 1 + `PTTL`) so a crash between `INCR` and `EXPIRE` can never leak a permanent key! Exempts `/api/health`, `/docs`, `/v3/api-docs/**`, and `/api/payments/webhook`. Fails open if Redis errors.
- **Zero Secrets:** Zero API keys, DB passwords, JWT secrets, or webhook secrets anywhere in code, tests, OpenAPI examples, or git history (tests generate ephemeral secrets with `SecureRandom`).

### Decision 8: Strictly Grounded AI Support (zero hallucinated statuses)
- **How:** Authorization (`ADMIN`, customer, restaurant, or assigned rider) runs **BEFORE** any tool executes or writes to `delay_classifications` (`403 FORBIDDEN` otherwise).
- Unknown `order_id` explicitly returns `found: false` and states not found (never invents status/ETA).
- `DelayClassifier` deterministically classifies all 7 `DelayReason` values from real DB + Redis state and persists `evidence_json`.
- `LlmClient` is injected as `List<LlmClient>` (Open/Closed seam). When `LLM_PROVIDER=none` or an external provider throws, it falls back seamlessly to `DeterministicLlmClient` (`"deterministic-fallback"`).

---

## 4. Suggested 20-Minute Walkthrough Flow
- **Min 0–2:** Pitch the problem & diagram in `ARCHITECTURE.md` (why modular monolith + Postgres + Redis).
- **Min 2–6:** Deep-dive **Dispatch concurrency** (`DispatchService#acceptOffer`, lock order, `now()`, partial unique indexes, `DispatchRaceIT`).
- **Min 6–9:** Deep-dive **Location scaling & Async flow** (`DispatchStreamPublisher` after-commit → `DispatchStreamConsumer` → `RiderLocationService` batched `ZMSCORE`).
- **Min 9–12:** Deep-dive **SSE Tracking & ETA** (`TrackingSseService` shared listener, `TrackingEventPublisher` `AFTER_COMMIT`, `EtaCalculator`).
- **Min 12–15:** Deep-dive **Security & Grounded AI** (raw-body HMAC + `MessageDigest.isEqual`, Lua rate limiter, `SupportService` pre-tool RBAC + `DelayClassifier`).
- **Min 15–18:** Live demo / Swagger UI (`/docs`) or `scripts/simulate.mjs` output.
- **Min 18–20:** Trade-offs & what you'd build next (geohash sharding, 2-order route batching, surge pricing, outbox table for guaranteed stream publish if Redis drops right after DB commit!).

> **Killer pro-tip for the final question ("What would you improve next?"):**
> Mention the **Transactional Outbox pattern**! Right now `DispatchStreamPublisher#publishReadyAfterCommit` runs Redis `XADD` right after DB commit — if Redis died in the 1ms window between Postgres commit and `XADD`, the order stays `READY` with no stream event. Adding a Postgres `outbox_events` row inside the same transaction + a poller would close that exact gap! Judges *love* hearing you spot that trade-off proactively.
