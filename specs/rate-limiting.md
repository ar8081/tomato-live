# Rate Limiting Specification (`008-rate-limiting`)

### REQ-008-1: Requests Within Limit Succeed; Exceeding Limit Returns `429 RATE_LIMITED` + `Retry-After`
- **Contract:** Cross-cutting `RateLimitFilter` (`api/tomato-openapi.yaml` `RateLimitedError`)
- **Rule / Invariant:** Executes an atomic Redis Lua script (`INCR` + `PEXPIRE` on count 1 + `PTTL`) under `ratelimit:api:<clientKey>`. Requests above `tomato.rate-limit.requests-per-minute` return `429` with `Retry-After >= 1` and `{"code":"RATE_LIMITED","message":"Rate limit exceeded","details":{"retry_after_seconds":...}}`. Fails open safely if Redis errors.
- **Test:** `RateLimitIT#requestsExceedingLimitReturn429WithRetryAfter`

### REQ-008-2: Health, Docs, and Payment Webhooks Bypass Rate Limiter
- **Contract:** `RateLimitFilter#shouldNotFilter`
- **Rule / Invariant:** `/api/health`, `/docs`, `/swagger-ui/**`, `/v3/api-docs/**`, and `/api/payments/webhook` are exempt so monitoring and signed payment gateway retries are never dropped.
- **Test:** `RateLimitIT#healthAndWebhookBypassRateLimiter`

### REQ-008-3: Independent Buckets per Client IP / Actor
- **Contract:** `RateLimitFilter#resolveClientKey`
- **Rule / Invariant:** Uses authenticated principal (`user:<id>`) when present, otherwise first IP in `X-Forwarded-For` or `remoteAddr` (`ip:<addr>`). Exhausting one client does not throttle another.
- **Test:** `RateLimitIT#differentClientsHaveIndependentBuckets`
