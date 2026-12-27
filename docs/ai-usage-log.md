# AI Usage Log — Tomato Live

Chronological record of AI-assisted work, tools/skills used, issues caught, and human verification performed.

## Day 1 — 2026-12-22 (AI-DLC Foundation & Contract Lock)
- **Tools used:** Antigravity CLI (`/plan` mode), solo AI-DLC skills (`write-intent`, `write-spec`, `write-plan`, `build-tdd`, `close-change`).
- **Generated / scaffolded:**
  - `.gitignore`, `.env.example`
  - `AGENTS.md` (pinned stack, module boundaries, 12 unbreakable rules)
  - `specs/README.md`, `changes/_templates/{intent,spec,plan}.md`, 5 skills under `.agents/skills/`
  - `docs/prd.md`, `docs/domain-model.md`, `docs/adr/001..006`, `docs/context-map.md`
  - `api/tomato-openapi.yaml` (OpenAPI 3.1 source of truth)
  - `ARCHITECTURE.md`, `README.md`, `docs/walkthrough-notes.md`
- **What we caught & fixed before committing:**
  - Local runbook contained a contest test webhook secret literal → added `TODO-AI-DLC.md` to `.gitignore` so zero secret literals enter git history.
  - Local JDK on `PATH` is Java 25 while target stack is Java 21 LTS, and Docker Desktop is not yet installed → flagged as Day 2 prerequisites with `D:`-drive install commands to keep `C:` drive free.
- **Human verification:** Reviewed plan artifact (`day1-implementation-plan.md`), confirmed OpenAPI field names & lock ordering before initial Day 1 commit.

## Day 2 — 2026-12-23 · Slice `001-bootstrap-and-auth` (`feat/001-bootstrap-and-auth`)
- **Workflow:** Compact `slice.md` → Red integration tests (Testcontainers Postgres 16 + Redis 7) → `.tests-locked` → Green (`common` + `identity`) → Unlock → `mvn verify` (**8/8 passed**).
- **Generated / implemented:**
  - `docker-compose.yml`, `backend/pom.xml` (Spring Boot 3.4.5, Java 21 release, Flyway, `springdoc-openapi` `/docs`, JJWT `0.12.6`, Testcontainers), `application.yml`, `application-test.yml`, `V1__init_schema.sql` (8 tables + 2 partial unique indexes).
  - `common`: `ErrorCode`, `ApiError`, `ApiException`, `GlobalExceptionHandler`, `OpenApiConfig`, `ClockConfig`, `HealthController`.
  - `identity`: `ActorRole`, `CurrentActor`, `Actor`, `ActorRepository`, `JwtService`, `JwtAuthFilter`, `SecurityConfig`, `EvalActorsDtos`, `EvalActorsService`, `EvalActorsController`.
  - Tests: `TestcontainersBase`, `TestSecurityProbeController`, `HealthAndDocsIT`, `SecurityRbacIT`, `EvalActorsIT`, `EvalActorsDisabledIT`.
- **Real issues caught & fixed:**
  - Docker Engine 29.10.2 rejected Testcontainers' default Docker API `1.32` (minimum `1.40`) → added `backend/src/test/resources/docker-java.properties` with `api.version=1.44`.
  - `@Container` on static fields stopped Postgres/Redis between test classes while Spring reused the cached `ApplicationContext` (causing `Connection refused` on `SecurityRbacIT`) → switched `TestcontainersBase` to the singleton container pattern (`static { POSTGRES.start(); REDIS.start(); }`).
- **Verification:** `mvn -f backend/pom.xml verify -Dmaven.repo.local=D:\.m2\repository` → **BUILD SUCCESS (8 tests, 0 failures, 0 errors, 53s)**.

## Day 2 — 2026-12-23 · Slice `002-orders-state-machine` (`feat/002-orders-state-machine`)
- **Workflow:** Full `intent.md` → `spec.md` → `plan.md` → Red tests (9/9 failed) → `.tests-locked` → Green → Unlock → `mvn verify` (**17/17 passed, 59s**).
- **Generated / implemented:**
  - `identity`: narrow `ActorPort`, `ActorSummary`, `ActorPortService` (keeps `order` decoupled from `Actor` JPA entity).
  - `order`: `OrderStatus`, `PaymentStatus`, `OrderDtos`, `OrderEntity`, `OrderStatusHistoryEntity`, `IdempotencyKeyEntity`, repositories (`findByIdForUpdate` pessimistic write lock), `OrderStateMachine`, `OrderPaymentPort`, `DispatchStreamPublisher` (after-commit Redis `XADD stream:dispatch`), `OrderService` (`TransactionTemplate` race recovery), `OrderController`.
  - Tests: `OrderLifecycleIT`, `OrderIdempotencyIT` (incl. 5-thread concurrent duplicate test colliding cleanly on `uq_idempotency_customer_key`), `OrderStateMachineIT`.
- **Verification:** `mvn -f backend/pom.xml verify -Dmaven.repo.local=D:\.m2\repository` → **BUILD SUCCESS (17 tests, 0 failures, 0 errors, 59s)**.

## Day 2 — 2026-12-23 · Slice `003-payment-webhook` (`feat/003-payment-webhook`)
- **Workflow:** Full `intent.md` → `spec.md` → `plan.md` → Red tests (6/6 failed) → `.tests-locked` → Green → Unlock → `mvn verify` (**23/23 passed, 1m 09s**).
- **Generated / implemented:**
  - `payment`: `PaymentWebhookDtos`, `WebhookSignatureVerifier` (raw-body HMAC-SHA256, `MessageDigest.isEqual`, 300s replay window), `PaymentWebhookService` (transactional dedup + amount check + `OrderPaymentPort`), `PaymentWebhookController` (`@RequestBody byte[]` verified before JSON parsing).
  - `common`: added `NoResourceFoundException` → `404 NOT_FOUND` in `GlobalExceptionHandler`.
  - Tests: `PaymentWebhookIT` (random per-run secret via `SecureRandom`, zero hardcoded secret literals).
- **Verification:** `mvn -f backend/pom.xml verify -Dmaven.repo.local=D:\.m2\repository` → **BUILD SUCCESS (23 tests, 0 failures, 0 errors, 1m 09s)**.

## Day 3 — 2026-12-24 · Slice `004-rider-locations` (`feat/004-rider-locations`)
- **Workflow:** Compact `slice.md` → Red tests (`RiderLocationIT`, 5/5 failed with `404 NOT_FOUND`) → `.tests-locked` → Green → Unlock → `mvn verify` (**28/28 passed, 1m 18s**).
- **Generated / implemented:**
  - `identity`: extended `ActorPort` / `ActorPortService` with `setRiderOnline` (`AND is_online <> ?` so steady-state GPS pings avoid Postgres writes) and `markRidersOffline`.
  - `location`: `LocationDtos`, `LocationPort` (narrow cross-module interface), `RiderLocationService` (`GEOADD riders:geo` in `(lng, lat)` order, `ZADD riders:last_seen`, `GEOSEARCH` + batched `ZMSCORE` freshness filter, `evictOfflineRiders`), `RiderLocationController` (`POST /api/riders/{id}/location`), `OfflineRiderSweeper` (`@Scheduled`).
  - Enabled `@EnableScheduling` on `TomatoLiveApplication`.
  - Tests: `RiderLocationIT` (5 ITs against real Testcontainers Postgres 16 + Redis 7).
- **Issues caught & fixed:**
  - PowerShell 5.1 split unquoted `-Dmaven.repo.local=...` on `.` → quoted `"-Dmaven.repo.local=D:\.m2\repository"`.
- **Verification:** `mvn -f backend/pom.xml verify "-Dmaven.repo.local=D:\.m2\repository"` → **BUILD SUCCESS (28 tests, 0 failures, 0 errors, 1m 18s)**.

## Day 3 — 2026-12-24 · Slice `005-async-dispatch` (`feat/005-async-dispatch`)
- **Workflow:** Full `intent.md` → `spec.md` → `plan.md` → Red tests (`DispatchLifecycleIT` 6 + `DispatchRaceIT` 3, **9/9 failed**) → `.tests-locked` → Green → Unlock & test-determinism polish → `mvn verify` (**37/37 passed, 1m 54s**).
- **Generated / implemented:**
  - `identity`: added `ActorPort#findAvailableRiderIds(Collection<UUID>)` filtering `role='RIDER' AND is_online=TRUE AND active_order_count < capacity`.
  - `order`: added narrow `OrderDispatchPort` (`findDispatchSnapshot`) so `dispatch` never touches `OrderEntity`.
  - `dispatch`: `DispatchDtos`, `DispatchService` (`listActiveOffers` DB-clock filter, `acceptOffer` exact `dispatch_offers → orders → actors` `FOR UPDATE` lock protocol + after-commit Pub/Sub `rider_assigned`, `tryCreateOffer` expanding `3 → 6 → 10 km` radii + `uq_dispatch_one_pending_per_order` guard, `sweepExpiredOffers` atomic `UPDATE ... RETURNING` + after-commit re-enqueue), `DispatchController`, `DispatchStreamConsumer` (`SmartLifecycle`, `XREADGROUP` on `dispatch-group`, `XACK` without `XDEL`), `DispatchTimeoutSweeper` (`@Scheduled` 5s).
  - Tests: `DispatchLifecycleIT` (6 ITs) + `DispatchRaceIT` (3 G1 concurrency/invariant ITs) against real Testcontainers Postgres 16 + Redis 7.
- **Issues caught & fixed:**
  - Spotting a potential test race in `DispatchLifecycleIT#expandingRadiusFindsFartherRiderAndHandlesNoRiders` where pinging the rider before calling `createReadyOrder` let the live `DispatchStreamConsumer` race against the direct `tryCreateOffer` call → moved `pingRider` after `createReadyOrder` (after unlocking) and re-verified `DispatchLifecycleIT`.
- **Verification:** `mvn -f backend/pom.xml verify "-Dmaven.repo.local=D:\.m2\repository"` → **BUILD SUCCESS (37 tests, 0 failures, 0 errors, 1m 54s)** + `DispatchLifecycleIT` re-run green.

## Day 4 — 2026-12-25 · Slice `006-live-tracking-sse` (`feat/006-live-tracking-sse`)
- **Workflow:** Compact `slice.md` → Red tests (`TrackingSseIT`, 4/4 failed) → `.tests-locked` → Green → Unlock → `mvn verify` (**41/41 passed, 1m 15s**).
- **Generated / implemented:**
  - `common`: explicit `MediaType.APPLICATION_JSON` on `GlobalExceptionHandler#handleApiException` so `Accept: text/event-stream` clients still receive JSON error envelopes.
  - `identity`: permitted `DispatcherType.ASYNC` and `DispatcherType.ERROR` in `SecurityConfig` (avoids spurious 401/403 on SSE close and `/error` forward).
  - `location` / `order`: immutable Spring events (`RiderLocationUpdatedEvent`, `OrderStatusChangedEvent`) + narrow `OrderTrackingPort` keeping one-way module boundaries.
  - `tracking`: `TrackingDtos`, `EtaCalculator` (Haversine `READY: rider→rest→delivery`, `PICKED_UP: rider→delivery`), `RedisPubSubConfig` (shared `RedisMessageListenerContainer`), `TrackingEventPublisher` (`AFTER_COMMIT` status events + active-order-only location events), `TrackingSseService` (immediate `snapshot`, 15s heartbeat, terminal close), `TrackingController` (`GET /api/orders/{id}/track`).
  - Tests: `TrackingSseIT` (4 ITs over real HTTP SSE + Redis Pub/Sub + Testcontainers).
- **Issues caught & fixed:**
  - During Red, unknown path `/api/orders/{id}/track` returned `401` instead of `404` because Spring forwarded to `/error` without `DispatcherType.ERROR` permitted in `SecurityConfig` → fixed cleanly alongside `DispatcherType.ASYNC`.
- **Verification:** `mvn -f backend/pom.xml verify "-Dmaven.repo.local=D:\.m2\repository"` → **BUILD SUCCESS (41 tests, 0 failures, 0 errors, 1m 15s)**.

## Day 4 — 2026-12-25 · Slice `007-ai-support` (`feat/007-ai-support`)
- **Workflow:** Full `intent.md` → `spec.md` → `plan.md` → Red tests (`SupportAskIT`, 5/5 failed with `404 NOT_FOUND`) → `.tests-locked` → Green → Unlock → `mvn verify` (**46/46 passed, 1m 34s**).
- **Generated / implemented:**
  - Narrow read-only ports: `LocationPort#isRiderOnline`, `OrderSupportPort` (`findSupportSnapshot`, `findOrderTimeline`), `DispatchHistoryPort` (`countExpiredOffers`, `countTotalOffers`).
  - `support`: `DelayReason`, `SupportDtos`, `LlmClient` (pluggable Open/Closed seam injected as `List<LlmClient>`), `DeterministicLlmClient` (`deterministic-fallback`), `DelayClassifier` (deterministic evidence-based classification persisted to `delay_classifications`), `SupportTools`, `SupportService` (pre-tool RBAC + automatic provider fallback), `SupportController` (`POST /api/support/ask`).
  - Tests: `SupportAskIT` (5 ITs covering all 6 delay reasons, missing order honesty, pre-tool auth, and validation).
- **Verification:** `mvn -f backend/pom.xml verify "-Dmaven.repo.local=D:\.m2\repository"` → **BUILD SUCCESS (46 tests, 0 failures, 0 errors, 1m 34s)**.

## Day 4 — 2026-12-25 · Slice `008-rate-limiting` (`feat/008-rate-limiting`)
- **Workflow:** Compact `slice.md` → Red tests (`RateLimitIT`, 2/3 failed returning `200` instead of `429`) → `.tests-locked` → Green → Unlock → `mvn verify` (**49/49 passed, 1m 15s**).
- **Generated / implemented:**
  - `common`: `RateLimitFilter` (`OncePerRequestFilter`, atomic Redis Lua script `INCR` + `PEXPIRE` + `PTTL`, `429 RATE_LIMITED` + `Retry-After`, exempts `/api/health`, `/docs`, `/swagger-ui/**`, `/v3/api-docs/**`, `/api/payments/webhook`, fail-open on Redis error).
  - Tests: `RateLimitIT` (3 ITs with `@TestPropertySource` overriding `requests-per-minute=3`).
- **Verification:** `mvn -f backend/pom.xml verify "-Dmaven.repo.local=D:\.m2\repository"` → **BUILD SUCCESS (49 tests, 0 failures, 0 errors, 1m 15s)**.

## Day 5 — 2026-12-26 · Slice `009-simulator-and-deploy` (`feat/009-simulator-and-deploy`)
- **Generated / implemented:**
  - `scripts/simulate.mjs`: zero-dependency Node.js 20+ G2 simulator (100 moving riders, 240 orders / 120s, idempotency + HMAC webhook + SSE snapshot + grounded AI support checks, p50/p95/p99 latency report, zero double-assignment & capacity invariant assertions).
  - `backend/Dockerfile` & `backend/.dockerignore`: multi-stage Java 21 LTS build, non-root runtime, honors `PORT`/`SERVER_PORT`, zero secrets.
  - `render.yaml` & `docs/deployment.md`: Render Blueprint + Railway deployment guide + incognito smoke-test checklist (through Jan 31, 2027).
  - `docs/interview-master-guide.md`: full 20-minute walkthrough script, core trade-offs, ≤ 600-char submission blurb, and module pointers.
  - Updated `README.md` with final checklist and simulator command.
- **Verification:** `node --check scripts/simulate.mjs` passed cleanly; full 49/49 ITs green on `main` (`c6b1483`). Docker Desktop was stopped locally during Day 5 generation — run `scripts/simulate.mjs` and deploy via `docs/deployment.md` before final submission.

## Live Deployment & G2 Verification — 2026-12-27 (`chore/ec2-deploy-config`)
- **Infra:** AWS EC2 (Ubuntu 26.04, 2 GB RAM + 2 GB swap), Docker Engine 29.10.2, `docker-compose.prod.yml` (internal-only Postgres 16, Redis 7, Spring Boot API + Caddy 2 reverse proxy on 80/443 with Let's Encrypt cert on `https://13.207.45.118.sslip.io` and `flush_interval -1` for zero-buffer SSE). Zero secrets committed; `PAYMENT_WEBHOOK_SECRET` and generated `DB_PASSWORD`/`JWT_SECRET` live only in `/opt/tomato-live/.env` (`chmod 600`).
- **Real bug caught & fixed:** First live simulator run delivered 240/240 orders with 0 dispatch/capacity violations, but `sseSnapshotsVerified` reported `4/10`. Live probing confirmed Caddy SSE framing was intact (`HTTP 200 text/event-stream`); `scripts/simulate.mjs` was calling `JSON.parse` on a single chunk before waiting for the `\n\n` SSE frame boundary → fixed frame buffering in `checkSseSnapshot`.
- **Verification (full rubric load over public HTTPS):** `100` moving riders (`3,819` pings), **`300/300` orders delivered**, **`0` invariant violations**, **`10/10` SSE snapshots**, **`5/5` grounded AI support checks**, create p50 `65ms` / p95 `148ms` / p99 `215ms`, webhook p50 `58ms`, dispatch p50 `727ms`, accept p50 `51ms`, `0` HTTP 429s.
