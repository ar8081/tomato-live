# Tomato Live — Food Delivery Backend

Backend service built with **Java 21, Spring Boot 3.4, PostgreSQL 16, Redis 7, SSE, and grounded AI support** for India AI Open 2026–2027 (Round 2 · Software Engineer Backend).

## Status (5-Day AI-DLC Build)
- **Live URL:** *(deploying on Day 5)*
- **Swagger UI (`/docs`):** *(deploying on Day 5)*
- **OpenAPI Contract:** [api/tomato-openapi.yaml](api/tomato-openapi.yaml)
- **Architecture:** [ARCHITECTURE.md](ARCHITECTURE.md)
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
| G2 | Simulator (100 riders, 200–300 orders / 2 min) | Planned (Day 5) |
| Bonus | Redis Rate Limiting (`429 RATE_LIMITED`) | Done (`feat/008-rate-limiting`, 49/49 ITs passing) |

## Environment Configuration
Copy `.env.example` to `.env` and populate values locally (never commit `.env`). See [.env.example](.env.example) for all supported variables.

## Local Setup (Available Starting Day 2)
```powershell
docker compose up -d
cd backend
./mvnw verify -Dmaven.repo.local=D:\.m2\repository
```
*(Java 21 LTS and Docker Desktop required for Day 2+.)*
