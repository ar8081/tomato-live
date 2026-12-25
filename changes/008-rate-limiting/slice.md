# Slice: 008-rate-limiting *(Compact template for low-risk slices)*

- **Date:** 2026-12-25
- **Milestone / Rubric ID:** Bonus (Redis Sliding/Fixed-Window Rate Limiting)
- **Modules Touched:** `common` (`RateLimitFilter`)
- **OpenAPI Endpoints Touched:** Cross-cutting filter returning `429 RATE_LIMITED` with `Retry-After` header

## Intent & Scope
- **Goal:** Protect API endpoints with an atomic Redis Lua-script rate limiter keyed by client identity (IP or authenticated user), returning `429 RATE_LIMITED` with `Retry-After` when exceeded, while skipping health, docs, and payment webhooks.
- **Out of Scope:** Per-plan tier billing, distributed API gateway replacement.
- **Walkthrough Question:** Why execute `INCR` + `PEXPIRE` + `PTTL` inside a single Redis Lua script instead of two separate commands?

## Requirements & Planned Tests

### REQ-008-1: Requests Within Limit Succeed; Exceeding Limit Returns `429 RATE_LIMITED` + `Retry-After`
- **Contract / Invariant:** When `tomato.rate-limit.enabled=true` and `requests-per-minute=3`, the first 3 requests succeed and the 4th returns `429` with `Retry-After >= 1` header and JSON `{"code":"RATE_LIMITED","message":"...","details":{...}}`.
- **Test:** `RateLimitIT#requestsExceedingLimitReturn429WithRetryAfter`

### REQ-008-2: Health, Docs, and Payment Webhooks Bypass Rate Limiter
- **Contract / Invariant:** `/api/health`, `/docs`, `/v3/api-docs/**`, and `/api/payments/webhook` are exempt so monitoring and signed payment gateway retries are never dropped.
- **Test:** `RateLimitIT#healthAndWebhookBypassRateLimiter`

### REQ-008-3: Independent Buckets per Client IP / Actor
- **Contract / Invariant:** Exhausting one client's bucket (`X-Forwarded-For` or separate auth principal) does not throttle a different client.
- **Test:** `RateLimitIT#differentClientsHaveIndependentBuckets`

## Mini TDD Plan
- [x] 1. Write Red tests (`RateLimitIT`) — confirm 4th request is not `429`
- [x] 2. Create `.tests-locked`
- [x] 3. Implement `RateLimitFilter` in `com.tomato.common` using atomic Redis Lua script (`INCR` + `PEXPIRE` + `PTTL`)
- [x] 4. Run `mvn verify "-Dmaven.repo.local=D:\.m2\repository"` until Green
- [x] 5. Remove `.tests-locked` & refactor if needed
- [x] 6. Close slice (`specs/rate-limiting.md`, `docs/ai-usage-log.md`, `docs/walkthrough-notes.md`, `README.md`, commit & push `feat/008-rate-limiting`)

## Verification
```powershell
mvn -f backend/pom.xml verify "-Dmaven.repo.local=D:\.m2\repository"
```
