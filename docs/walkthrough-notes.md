# AI Walkthrough Notes — Tomato Live

Interview prep sheet (50% of total score = 20-minute walkthrough). Update with exact Java class/method names after every slice closes.

## 3-Line Submission Blurb Draft (≤ 600 chars — Interview Starts Here!)
> *(Refine on Day 5 with real simulator numbers & live latency.)*  
> Tomato Live is a single-city food delivery backend handling order lifecycle, async rider dispatch, live SSE tracking with ETA, signed payment webhooks, and grounded AI support. Built as a modular Java 21 + Spring Boot 3.4 monolith with PostgreSQL 16 (row locks, partial unique indexes, DB-clock offer expiry), Redis 7 (GEO, offline ZSET, Streams, Pub/Sub, rate limiting), and Testcontainers race tests. Next, I would shard Redis GEO by city zone, add multi-order route batching and surge pricing, and split dispatch workers horizontally.

## Core Judge Questions (Know Cold)

### 1. How do you prevent double assignment under concurrency?
- `ACCEPTED -> READY` publishes to Redis Stream `stream:dispatch` (never assigns inline).
- Partial unique index `uq_dispatch_one_pending_per_order` prevents parallel workers from creating duplicate active offers.
- `acceptOffer(...)` (`DispatchService#acceptOffer`) runs in **one PostgreSQL transaction**, locking rows in fixed order `dispatch_offers -> orders -> actors` (`SELECT ... FOR UPDATE`) to avoid deadlocks.
- Checks `assigned_rider_id IS NULL`, `offer.status == PENDING`, `offer.expires_at > now()`, and `active_order_count < capacity`.
- Backed by partial unique index `uq_dispatch_one_accepted_per_order` as a DB-level invariant.
- *Evidence:* `DispatchRaceIT` (3 G1 parallel race tests, 37/37 ITs passing) + G2 simulator (Day 5).

### 2. What happens when a rider accepts *after* the 30-second timeout?
- Expiry is checked using **PostgreSQL `now()`** (`expires_at > now()`), never application clock — so even before the sweeper ticks, late accepts fail cleanly with `409 OFFER_EXPIRED`.
- Timeout sweeper marks expired `PENDING` offers `EXPIRED` and re-enqueues the order to `stream:dispatch` for the next nearest free online rider (excluding previously offered riders).

### 3. How do location writes scale?
- High-frequency pings (every 5s) go to **Redis** (`GEOADD riders:geo` + `ZADD riders:last_seen`), not PostgreSQL.
- Tiny memory footprint (one entry overwritten per rider), O(log N) `GEOSEARCH`, single range filter for 60s offline eviction.
- Only riders with active orders emit Pub/Sub events to SSE subscribers.
- *At 10× scale:* shard `riders:geo` by city zone/geohash, throttle/batch updates, run stateless app replicas behind a load balancer.

### 4. Security & Grounding Extras
- **Payment webhook:** raw body bytes + HMAC-SHA256 + `MessageDigest.isEqual` (constant-time) + 300s replay window + `payment_webhook_events` dedup table.
- **`Idempotency-Key`:** scoped to `(customer_id, key)` with SHA-256 payload hash check (`409 IDEMPOTENCY_CONFLICT` on mismatch) and DB `UNIQUE` constraint.
- **AI support:** authorization checked before tools run; answers strictly from tool outputs (`get_order_status`, `get_order_timeline`, `get_delay_analysis`); deterministic fallback if `LLM_PROVIDER=none`.

## Module Pointer Index *(Populate Days 2–5)*
- `identity`: `SecurityConfig#securityFilterChain` (stateless JWT + custom JSON 401/403 handlers), `JwtAuthFilter#doFilterInternal`, `JwtService#issueToken` / `parseToken` (JJWT HS256, >=32-byte key check), `EvalActorsService#seedActors` (gated by `EVAL_HOOKS_ENABLED`, batch BCrypt hash of random UUID), `EvalActorsController#seedActors` (`POST /api/eval/actors`), `CurrentActor` record (cross-module boundary).
- `order`: `OrderController`, `OrderService#createOrder` (SHA-256 request hash + `TransactionTemplate` recovery on `uq_idempotency_customer_key` race), `OrderService#updateStatus` (pessimistic row lock `findByIdForUpdate`, atomic `active_order_count` decrement on `DELIVERED`/`CANCELLED`), `OrderStateMachine#validateTransition` (payment gate on `PLACED->ACCEPTED`, role checks, cancel rules), `DispatchStreamPublisher#publishReadyAfterCommit` (`TransactionSynchronization.afterCommit` → Redis `XADD stream:dispatch`), `OrderPaymentPort` (narrow cross-module contract for `payment`).
- `payment`: `PaymentWebhookController#handleWebhook` (`@RequestBody byte[]` verified BEFORE JSON parse), `WebhookSignatureVerifier#verify` (HMAC-SHA256 over `"<t>.<raw body>"`, constant-time `MessageDigest.isEqual`, 300s replay check), `PaymentWebhookService#processEvent` (`ON CONFLICT (event_id) DO NOTHING` dedup + atomic rollback on amount mismatch + `OrderPaymentPort`).
- `location`: `RiderLocationController#updateLocation` (`POST /api/riders/{id}/location`), `RiderLocationService#recordPing` (`GEOADD riders:geo lng lat`, `ZADD riders:last_seen`, zero-churn `setRiderOnline` guarded by `AND is_online <> ?`), `RiderLocationService#findNearestOnlineRiders` (`GEOSEARCH` ascending + single batched `ZMSCORE` offline filter), `RiderLocationService#evictOfflineRiders` + `OfflineRiderSweeper#sweep` (every 15s), `LocationPort` (narrow cross-module boundary).
- `dispatch`: `DispatchController` (`GET /api/riders/{id}/offers`, `POST /api/riders/{id}/offers/{offerId}/accept`), `DispatchService#listActiveOffers` (PostgreSQL `expires_at > now()`), `DispatchService#acceptOffer` (fixed lock order `dispatch_offers -> orders -> actors`, capacity check/increment, `DuplicateKeyException` -> `409 ORDER_ALREADY_ASSIGNED`, after-commit Pub/Sub `rider_assigned` to `order:events:<orderId>`), `DispatchService#tryCreateOffer` (`3->6->10 km` expanding radii + `uq_dispatch_one_pending_per_order`), `DispatchService#sweepExpiredOffers` (`UPDATE ... RETURNING` + after-commit re-enqueue), `DispatchStreamConsumer` (`SmartLifecycle`, consumer group `dispatch-group`, `XACK` only), `DispatchTimeoutSweeper` (`@Scheduled` 5s).
- `tracking`: `TrackingController#track` (`GET /api/orders/{id}/track`, `text/event-stream`), `TrackingSseService#subscribe` (immediate `snapshot`, shared `RedisMessageListenerContainer` fanout on `order:events:<orderId>`, 15s heartbeat, auto-close on `DELIVERED`/`CANCELLED`), `TrackingEventPublisher` (`@TransactionalEventListener(AFTER_COMMIT)` on `OrderStatusChangedEvent` + active-order-only `RiderLocationUpdatedEvent`), `EtaCalculator#computeEtaSeconds` (Haversine `25 km/h` default).
- `support`: `SupportController#ask` (`POST /api/support/ask`), `SupportService#ask` (pre-tool ownership/role check, missing-order honesty, `List<LlmClient>` seam with automatic fallback to `DeterministicLlmClient`), `SupportTools` (`get_order_status`, `get_order_timeline`, `get_delay_analysis`), `DelayClassifier#classifyAndPersist` (persists real DB/Redis evidence JSON to `delay_classifications`), narrow ports `OrderSupportPort`, `DispatchHistoryPort`, `LocationPort#isRiderOnline`.
- `common` (errors / OpenAPI / health / rate limit): `ErrorCode`, `ApiError`, `ApiException`, `GlobalExceptionHandler` (explicit `MediaType.APPLICATION_JSON`), `OpenApiConfig#tomatoOpenApi` (`bearerAuth` scheme at `/docs`), `ClockConfig#utcClock`, `HealthController#health` (`GET /api/health`), `RateLimitFilter#doFilterInternal` (atomic Redis Lua script `INCR`+`PEXPIRE`+`PTTL`, `429 RATE_LIMITED` + `Retry-After`, exempts health/docs/webhooks, fail-open).
