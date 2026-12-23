# Slice: 001-bootstrap-and-auth *(Low-risk — compact SDD+TDD)*

- **Date:** 2026-12-23
- **Branch:** `feat/001-bootstrap-and-auth`
- **Milestone / Rubric ID:** M1 (10 pts — API Design, Auth, Validation, Errors, `/docs`) + Foundation
- **Modules Touched:** `common`, `identity`
- **OpenAPI Endpoints Touched:** `GET /api/health`, `POST /api/eval/actors` *(plus Swagger UI at `/docs`)*

## Intent & Scope
- **Goal:** Bootstrap the runnable Spring Boot 3.4 (Java 21, Maven) backend with local PostgreSQL 16 + Redis 7 (`docker-compose.yml`), Flyway `V1__init_schema.sql`, JWT auth/RBAC, global error envelope, `/docs` OpenAPI UI, health check, and env-gated `POST /api/eval/actors`.
- **Out of Scope:** Order CRUD/state machine (`002`), payment webhook (`003`), Redis GEO (`004`), dispatch (`005`), SSE (`006`), AI support (`007`), rate limiting (`008`).
- **Walkthrough Question:** How do JWT authentication, role-based access control, and the uniform `{code, message, details}` error envelope protect every endpoint (including Spring Security 401/403 filter errors, not just controller exceptions)?

## Requirements & Planned Tests

### REQ-001-1: Health Check
- **Contract:** `GET /api/health` (public, no JWT) returns `200` with `{"status": "UP", "timestamp": "<ISO-8601 Z>"}`.
- **Test:** `HealthAndDocsIT#healthReturnsUpWithUtcTimestamp`

### REQ-001-2: OpenAPI & Swagger UI at `/docs`
- **Contract:** `GET /docs` serves Swagger UI (redirect or 200 HTML); `GET /v3/api-docs` returns valid OpenAPI JSON defining Bearer JWT security scheme.
- **Test:** `HealthAndDocsIT#swaggerDocsAndOpenApiJsonAreAccessible`

### REQ-001-3: Uniform Error Envelope on Validation Errors
- **Contract:** Invalid request body / missing required field / constraint violation returns `400` with `{"code": "VALIDATION_ERROR", "message": "...", "details": {...}}`.
- **Test:** `EvalActorsIT#evalActorsInvalidRequestReturnsValidationErrorEnvelope`

### REQ-001-4: JWT Authentication (401 on Missing / Invalid / Expired Token)
- **Contract:** Protected endpoints reject missing, malformed, or tampered/expired JWTs with `401` and `{"code": "UNAUTHORIZED", "message": "...", "details": null}`.
- **Test:** `SecurityRbacIT#protectedEndpointRejectsMissingAndInvalidJwtWith401Envelope`

### REQ-001-5: Role-Based Access Control (403 on Wrong Role)
- **Contract:** Valid JWT with a role not permitted by the endpoint returns `403` with `{"code": "FORBIDDEN", "message": "...", "details": null}`.
- **Test:** `SecurityRbacIT#protectedEndpointRejectsWrongRoleWith403Envelope`

### REQ-001-6: Eval Actors Hook Disabled by Default
- **Contract:** When `EVAL_HOOKS_ENABLED=false` (default), `POST /api/eval/actors` returns `403` with `{"code": "FORBIDDEN", "message": "...", "details": null}` and creates no DB rows.
- **Test:** `EvalActorsDisabledIT#evalActorsReturns403WhenDisabled`

### REQ-001-7: Eval Actors Hook Enabled Returns Exact Contract Shape
- **Contract:** When `EVAL_HOOKS_ENABLED=true`, `POST /api/eval/actors` accepts `{"riders", "restaurants", "customers", "near": {"lat", "lng"}, "rider_capacity"?}` (default capacity `2`), persists actors in PostgreSQL (`actors`), and returns `200` with `{"riders": [{"id", "token", "capacity"}], "restaurants": [{"id", "token"}], "customers": [{"id", "token"}]}` where each JWT parses with matching `sub` (actor UUID) and `role`.
- **Test:** `EvalActorsIT#evalActorsSeedsActorsAndReturnsValidJwtTokens`

### REQ-001-8: Flyway Schema Validation & Partial Unique Indexes
- **Contract:** `V1__init_schema.sql` creates all 8 tables from `docs/domain-model.md` (including `uq_dispatch_one_pending_per_order` and `uq_dispatch_one_accepted_per_order`), and Hibernate boots cleanly with `ddl-auto=validate` against real PostgreSQL 16 (Testcontainers).
- **Test:** `EvalActorsIT#contextLoadsWithFlywaySchemaValidation`

## Mini TDD Plan
- [x] 1. `docker-compose.yml`, `backend/pom.xml`, `application.yml`, `application-test.yml`, `V1__init_schema.sql` *(note: using installed `mvn` + `D:\.m2\repository`; wrapper optional)*
- [x] 2. `common` module: `ErrorCode`, `ApiError`, `ApiException`, `GlobalExceptionHandler`, `OpenApiConfig`, `ClockConfig`, `HealthController`
- [x] 3. `identity` module: `Actor`, `ActorRole`, `ActorRepository`, `CurrentActor`, `JwtService`, `JwtAuthFilter`, `SecurityConfig`, `EvalActorsDtos`, `EvalActorsController`, `EvalActorsService`
- [x] 4. **Red:** Wrote `TestcontainersBase`, `TestSecurityProbeController`, `HealthAndDocsIT`, `SecurityRbacIT`, `EvalActorsIT`, `EvalActorsDisabledIT` — verified real failures (1 passed schema check, 7 failed Red)
- [x] 5. Created `.tests-locked`
- [x] 6. **Green:** Implemented minimal production code; fixed Testcontainers container lifecycle (`singleton`) and Docker Engine 29 API version (`api.version=1.44`)
- [x] 7. Removed `.tests-locked`, re-ran `mvn verify` → **8/8 GREEN (53s)**
- [x] 8. `close-change`: updated `specs/identity-and-platform.md`, `docs/ai-usage-log.md`, `docs/walkthrough-notes.md`, `README.md`

## Verification
```powershell
cd backend
./mvnw verify -Dmaven.repo.local=D:\.m2\repository
```
