# Tomato Live — Food Delivery Backend

Backend service built with **Java 21, Spring Boot 3.4, PostgreSQL 16, Redis 7, SSE, grounded AI support, and Redis Lua rate limiting** for India AI Open 2026–2027 (Round 2 · Software Engineer Backend).

## Status (Deployed Live over HTTPS · 49/49 ITs · G2 300/300 Passed)
- **Live URL:** https://13.207.45.118.sslip.io
- **Health Check:** https://13.207.45.118.sslip.io/api/health
- **Swagger UI (`/docs`):** https://13.207.45.118.sslip.io/docs
- **OpenAPI JSON:** https://13.207.45.118.sslip.io/v3/api-docs
- **OpenAPI Contract:** [api/tomato-openapi.yaml](api/tomato-openapi.yaml)
- **Architecture:** [ARCHITECTURE.md](ARCHITECTURE.md)
- **Deployment Guide:** [docs/deployment.md](docs/deployment.md)
- **20-Min Interview Master Guide:** [docs/interview-master-guide.md](docs/interview-master-guide.md)
- **AI Usage Log:** [docs/ai-usage-log.md](docs/ai-usage-log.md)

## Feature Checklist
| ID | Feature | Status |
|---|---|---|
| M1 | JWT Auth, RBAC, Validation, Error Envelope, `/docs` | Done & Live (`8/8` ITs) |
| M2 | Order State Machine & `Idempotency-Key` | Done & Live (`17/17` ITs) |
| M3 | Rider Locations (Redis GEO, 60s offline ZSET) | Done & Live (`28/28` ITs) |
| M4 | Async Dispatch (Redis Streams, 30s timeout, 0 double assign) | Done & Live (`37/37` ITs) |
| M5 | Live Tracking SSE & Updating ETA | Done & Live (`41/41` ITs) |
| M6 | Signed, Replay-Safe, Idempotent Payment Webhook | Done & Live (`23/23` ITs) |
| M7 | Grounded AI Support & Delay Classification | Done & Live (`46/46` ITs) |
| G1 | Dispatch Race Integration Tests (Testcontainers) | Done (`DispatchRaceIT`, `3/3` race tests) |
| G2 | Simulator (100 riders, 300 orders over 120s — live HTTPS) | **Done & Verified (`300/300` delivered, `0` violations)** |
| Bonus | Redis Rate Limiting (`429 RATE_LIMITED`) | Done & Live (`49/49` ITs) |

## Live G2 Benchmark (`https://13.207.45.118.sslip.io`, AWS EC2 t3.small)
| Metric | Result |
|---|---|
| Moving riders / GPS pings | `100` riders / `3,819` pings |
| Orders created → ready → assigned → delivered | **`300 / 300 / 300 / 300`** |
| Double assignments / capacity overruns / violations | **`0 / 0 / 0`** (`maxRiderActiveObserved = 2` of capacity `3`) |
| SSE live snapshots / grounded AI support probes | **`10/10` / `5/5`** |
| `POST /api/orders` latency | p50 **`65ms`**, p95 **`148ms`**, p99 **`215ms`** |
| `POST /api/payments/webhook` latency | p50 **`58ms`**, p95 **`131ms`** |
| `READY → accepted` dispatch latency (incl. poll) | p50 **`727ms`**, p95 **`1354ms`** |
| `POST .../accept` latency | p50 **`51ms`**, p95 **`127ms`** |

## Environment Configuration
Copy `.env.example` to `.env` and populate values locally (never commit `.env`). See [.env.example](.env.example) for all supported variables.

## Local Setup & Verification
```powershell
# 1. Start PostgreSQL 16 + Redis 7
docker compose up -d

# 2. Run full integration test suite (49/49 Testcontainers ITs)
mvn -f backend/pom.xml verify "-Dmaven.repo.local=D:\.m2\repository"

# 3. Run the backend locally (load .env into process env first)
Get-Content .env | Where-Object { $_ -match '^\s*[^#]\S*=' } | ForEach-Object {
    $k, $v = $_ -split '=', 2
    [System.Environment]::SetEnvironmentVariable($k.Trim(), $v.Trim(), 'Process')
}
mvn -f backend/pom.xml spring-boot:run "-Dmaven.repo.local=D:\.m2\repository"

# 4. Run G2 simulator (100 moving riders, 240 orders over 120s)
node scripts/simulate.mjs --base-url http://localhost:8080 --riders 100 --orders 240 --duration-sec 120
```
*(Open **http://localhost:8080/docs** for interactive Swagger UI.)*
