# Tomato Live — Food Delivery Backend

Backend service built with **Java 21, Spring Boot 3.4, PostgreSQL 16, Redis 7, SSE, grounded AI support, and Redis Lua rate limiting** for India AI Open 2026–2027 (Round 2 · Software Engineer Backend).

## Status (All Slices 001–009 Complete · 49/49 ITs Passing)
- **Live URL:** *(deploy in ~10 min using [docs/deployment.md](docs/deployment.md) and paste URL here)*
- **Swagger UI (`/docs`):** `<LIVE_URL>/docs`
- **OpenAPI Contract:** [api/tomato-openapi.yaml](api/tomato-openapi.yaml)
- **Architecture:** [ARCHITECTURE.md](ARCHITECTURE.md)
- **Deployment Guide:** [docs/deployment.md](docs/deployment.md)
- **20-Min Interview Master Guide:** [docs/interview-master-guide.md](docs/interview-master-guide.md)
- **AI Usage Log:** [docs/ai-usage-log.md](docs/ai-usage-log.md)

## Feature Checklist
| ID | Feature | Status |
|---|---|---|
| M1 | JWT Auth, RBAC, Validation, Error Envelope, `/docs` | Done (`feat/001-bootstrap-and-auth`, 8/8 ITs passing) |
| M2 | Order State Machine & `Idempotency-Key` | Done (`feat/002-orders-state-machine`, 17/17 ITs passing) |
| M3 | Rider Locations (Redis GEO, 60s offline ZSET) | Done (`feat/004-rider-locations`, 28/28 ITs passing) |
| M4 | Async Dispatch (Redis Streams, 30s timeout, 0 double assign) | Done (`feat/005-async-dispatch`, 37/37 ITs passing) |
| M5 | Live Tracking SSE & Updating ETA | Done (`feat/006-live-tracking-sse`, 41/41 ITs passing) |
| M6 | Signed, Replay-Safe, Idempotent Payment Webhook | Done (`feat/003-payment-webhook`, 23/23 ITs passing) |
| M7 | Grounded AI Support & Delay Classification | Done (`feat/007-ai-support`, 46/46 ITs passing) |
| G1 | Dispatch Race Integration Tests (Testcontainers) | Done (`DispatchRaceIT`, 3/3 race tests passing) |
| G2 | Simulator (100 riders, 200–300 orders / 2 min) | Ready (`scripts/simulate.mjs`, Node.js 20+) |
| Bonus | Redis Rate Limiting (`429 RATE_LIMITED`) | Done (`feat/008-rate-limiting`, 49/49 ITs passing) |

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
