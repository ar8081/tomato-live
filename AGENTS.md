# AGENTS.md — Tomato Live

Always-on instructions for any AI agent working in this repository.

## Project & Stack (Locked)
- **Project:** Tomato Live — food delivery backend (India AI Open 2026–2027, Round 2, Backend).
- **Language / Framework:** Java 21 LTS + Spring Boot 3.4 (Maven, under `backend/`).
- **Auth / Docs:** Spring Security (JWT) + `springdoc-openapi` serving Swagger UI at **`/docs`**.
- **Primary DB:** PostgreSQL 16+ + Flyway migrations + Hibernate `ddl-auto=validate`.
- **Geo / Queue / Realtime / Rate Limit:** Redis 7+ (GEO index, `last_seen` ZSET, Redis Streams, Pub/Sub, sliding-window/token-bucket).
- **Realtime Protocol:** Server-Sent Events (SSE) on `GET /api/orders/{id}/track`.
- **AI Support:** Pluggable `LlmClient` interface with strict tool-calling and deterministic fallback when `LLM_PROVIDER=none`.
- **Testing:** JUnit 5 + Testcontainers (real PostgreSQL + Redis, never H2).
- **Money & Time:** Integer minor units (`paise`, `BIGINT`/`long`); UTC `timestamptz` (ISO-8601 `Z` in JSON).

## Commands
- Build & unit/integration tests (from `backend/`):
  - `./mvnw test -Dmaven.repo.local=D:\.m2\repository`
  - `./mvnw verify -Dmaven.repo.local=D:\.m2\repository`
- Local infra: `docker compose up -d`

## Module Boundaries (`backend/src/main/java/com/tomato/`)
One-way dependencies only. Communicate across modules via narrow service interfaces/DTO records — **no cross-module JPA entity references**.

| Module | Responsibility | Allowed Dependencies |
|---|---|---|
| `common` | Error envelope, `GlobalExceptionHandler`, OpenAPI config, rate limiter, time/money utils | (none) |
| `identity` | Actors, JWT auth, RBAC, `POST /api/eval/actors` | `common` |
| `order` | Orders, state machine, `Idempotency-Key`, status history | `common`, `identity` |
| `payment` | Payment records, webhook HMAC/replay/dedup | `common`, `order` |
| `location` | Redis GEO pings, 60s offline ZSET, nearest-rider query | `common`, `identity` |
| `dispatch` | Redis Streams consumer, offers, 30s timeout sweeper, locked accept | `common`, `identity`, `order`, `location` |
| `tracking` | Redis Pub/Sub → SSE gateway, Haversine ETA | `common`, `identity`, `order`, `location` |
| `support` | `POST /api/support/ask`, `LlmClient`, grounded tools, delay classifier | `common`, `identity`, `order`, `payment`, `dispatch`, `location` |

## Solo AI-DLC Workflow (Every Slice)
1. Foundation docs live in `docs/prd.md`, `docs/domain-model.md`, `docs/adr/`, and `api/tomato-openapi.yaml`.
2. For each slice `changes/<NNN>-<name>/`:
   - Run work on its own branch: `feat/<NNN>-<name>` (never develop directly on `main`).
   - **Low-risk slices** (`001`, `004`, `006`, `008`): compact `slice.md` → `build-tdd` → `close-change` → push branch → **user merges to `main`**.
   - **Critical high-risk slices** (`002-orders`, `003-payment`, `005-dispatch`, `007-ai-support`): `write-intent` → `write-spec` → `write-plan` → `build-tdd` (Red → `.tests-locked` → Green → Unlock & Refactor) → `close-change` → push branch → **user merges to `main`**.
   - Every closed slice updates `specs/<capability>.md`, `docs/ai-usage-log.md`, `docs/walkthrough-notes.md`, and the `README.md` feature checklist.
3. **Deploy early:** Ship a thin walking skeleton live (HTTPS + `/api/health` + `/docs` + Postgres + Redis) on **Day 2 night** and verify each subsequent slice live (mandatory items count only if working on the live link).
4. Explain file changes and commands clearly before modifying files or running destructive commands.
5. Keep code small, modular, and explainable — 50% of the score is a 20-minute AI code walkthrough.

## 12 Unbreakable Rules
1. **Contract wins:** Never invent an endpoint, field, status, or error code outside `api/tomato-openapi.yaml`.
2. **Async dispatch only:** `POST /api/orders/{id}/status` (to `READY`) publishes a dispatch event to Redis Streams; it **never** assigns a rider inside the HTTP request thread.
3. **Zero double assignment:** Assignment uses a DB transaction with deterministic row locks (`SELECT ... FOR UPDATE` on `dispatch_offers` → `orders` → `actors`) plus a partial unique index ensuring at most one `ACCEPTED` offer per order. Never rely on in-memory locks.
4. **Rider capacity invariant:** Check and increment `active_order_count < capacity` atomically inside the same DB transaction before marking an offer `ACCEPTED`.
5. **Post-timeout accept safety:** An offer is only accepted if `status = 'PENDING' AND expires_at > now()` using the **PostgreSQL clock (`now()`)**, never `Instant.now()`. Late accepts return `409 OFFER_EXPIRED`.
6. **Payment integrity:** Verify HMAC-SHA256 over `"<t>.<raw body>"` using constant-time comparison (`MessageDigest.isEqual`), reject stale timestamps (`|now - t| > 300s`), deduplicate by webhook event `id`, and reject `PLACED -> ACCEPTED` unless payment is `SUCCEEDED`.
7. **Money & Time:** Store money as integer minor units (paise, `BIGINT`/`long`), never `float`/`double`. Store timestamps as UTC `timestamptz`, ISO-8601 `Z` in JSON.
8. **Schema discipline:** Flyway migrations only; never edit an already-applied migration; Hibernate `ddl-auto=validate`.
9. **Module boundaries:** One-way dependencies via interfaces/records; no cross-module JPA entity references.
10. **AI grounding:** `POST /api/support/ask` **never** invents an order status — every factual claim comes from tool-call output on real DB/Redis state.
11. **Consistent errors:** Every error uses `{ "code": "...", "message": "...", "details": ... }`.
12. **Zero secrets:** No API keys, DB passwords, JWT secrets, or webhook secret literals in code, tests, OpenAPI examples, or git history.
