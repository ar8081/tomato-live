# Product Requirements Document (PRD) — Tomato Live

## 1. Vision & Context
Tomato Live is a backend platform for a single-city food delivery service handling **50,000 orders/day** (~0.6 orders/sec average, burstier at meal peaks; evaluation stress target: **100 moving riders, 200–300 orders in 2 minutes**).

**Primary goals:**
- Asynchronous dispatch within seconds when an order becomes `READY`.
- **Zero double assignment** and **strict rider capacity enforcement** under concurrent load.
- Live customer tracking via **SSE** with continuously updating **ETA**.
- Signed, replay-safe, idempotent **payment webhook** gating order acceptance.
- Strictly grounded **AI support endpoint** answering *"where is my order?"* and *"why is it late?"* via real tool calls.

## 2. Functional Requirements (Mapped to Rubric)

| ID | Capability | Requirement Summary | Pts |
|---|---|---|---|
| **M1** | API & Auth | JWT Bearer auth, roles (`CUSTOMER`, `RESTAURANT`, `RIDER`, `ADMIN`), request validation, uniform error envelope `{code, message, details}`, Swagger UI at `/docs`. | 10 |
| **M2** | Orders & State Machine | Legal lifecycle `PLACED → ACCEPTED → READY → PICKED_UP → DELIVERED` + cancel rules; `POST /api/orders` requires `Idempotency-Key`; records transition history. | 15 |
| **M3** | Rider Locations | High-frequency `POST /api/riders/{id}/location` stored in Redis GEO; nearest-rider query; rider silent >60s treated as offline. | 10 |
| **M4** | Async Dispatch | Publishing `READY` pushes to Redis Streams (never assigns in HTTP thread); background worker offers nearest free online rider within expanding radius; 30s offer timeout triggers retry to next rider; 0 double assignments & capacity respected. | 20 |
| **M5** | Live Tracking | `GET /api/orders/{id}/track` SSE stream emitting initial snapshot + live status/location/ETA updates via Redis Pub/Sub. | 15 |
| **M6** | Payments | `POST /api/payments/webhook` verifies HMAC-SHA256 over `"<t>.<raw body>"`, rejects stale timestamps, deduplicates by event `id`; `PLACED → ACCEPTED` allowed only after `payment_status = SUCCEEDED`. | 10 |
| **M7** | AI Support | `POST /api/support/ask` answers via real tool calls against DB/Redis (zero hallucinated statuses) and classifies ops delay reasons. | 10 |
| **Eng** | Engineering | Testcontainers integration tests, live HTTPS deploy (up until Jan 31, 2027), `README.md`, `ARCHITECTURE.md`, `.env.example`, AI usage log. | 10 |
| **G1** | Race Tests | Integration tests proving concurrency invariants (double-accept, capacity, post-timeout accept, duplicate worker). | — |
| **G2** | Simulator | Script driving 100 moving riders and 200–300 orders over ~2 minutes asserting zero invariant violations. | — |
| **Bonus** | Rate Limiting | Planned first: Redis token-bucket / sliding-window returning `429 RATE_LIMITED`. Batching (2 orders) & surge assignment are stretch-only after M1–M7 pass simulator. | +30 |

## 3. Exact Contest Evaluation Hooks
- `POST /api/eval/actors` (enabled only when `EVAL_HOOKS_ENABLED=true`): seeds riders (with `capacity`), restaurants, and customers near `{lat, lng}` and returns JWT tokens.
- `GET /api/riders/{id}/offers`: returns `{"offers": [{"offer_id", "order_id"}]}` for active non-expired `PENDING` offers.
- `POST /api/payments/webhook`: reads `X-Signature: t=<unix>,v1=<hex>` and raw JSON body `{"id", "type": "payment.succeeded", "data": {"order_id", "amount"}}`. Secret injected solely via `PAYMENT_WEBHOOK_SECRET` env var.
- Order JSON responses always include `id`, `status`, and `total` (integer minor units).

## 4. Key Edge Cases & Required Behaviors
1. **Duplicate `Idempotency-Key`:**
   - Same `(customer_id, key)` + same request payload hash → return original order (`200`/`201`, no duplicate row).
   - Same `(customer_id, key)` + different payload hash → `409 IDEMPOTENCY_CONFLICT`.
   - Concurrent duplicate requests → DB unique constraint guarantees a single order row.
2. **Payment webhook anomalies:**
   - Missing/malformed `X-Signature` or wrong HMAC → `401 INVALID_SIGNATURE`.
   - Stale timestamp (`|now - t| > 300s`) → `401 WEBHOOK_REPLAY`.
   - Repeated event `id` → `200` idempotent no-op (no double state mutation).
   - `amount != order.total` → reject without marking paid (`400 VALIDATION_ERROR`).
   - `PLACED → ACCEPTED` before payment succeeds → `409 PAYMENT_REQUIRED`.
3. **Silent rider:** No ping for >60s excludes rider from nearest-rider offers and marks them offline on cleanup sweep.
4. **Simultaneous offer accepts:** 10 concurrent accepts on the same offer → exactly 1 succeeds, 9 return `409`.
5. **Capacity race:** Rider with `capacity = 1` concurrently accepting 2 different offers → exactly 1 succeeds, `active_order_count = 1`.
6. **Post-timeout accept:** Offer accepted after `expires_at` (checked using **PostgreSQL `now()`**) → `409 OFFER_EXPIRED`, even if sweeper job has not yet flipped the row.
7. **No riders available:** Order remains `READY` and is retried on next dispatch attempt without crashing or dropping.
8. **AI support edge cases:**
   - Non-existent order → explicitly states order was not found (never invents status/ETA).
   - Unauthorized caller asking about someone else's order → `403 FORBIDDEN`.
   - LLM provider outage or `LLM_PROVIDER=none` → deterministic tool-calling fallback builds a grounded answer directly from DB/Redis tool output.

## 5. Non-Functional Requirements
- **Zero secrets** in code, tests, OpenAPI examples, or git history.
- **Modular & explainable** codebase suitable for a 20-minute walkthrough.
- **Live uptime** in incognito mode through **January 31, 2027**.
