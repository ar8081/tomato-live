# Identity & Platform Specification (`001-bootstrap-and-auth`)

### REQ-001-1: Health Check
- **Contract:** `GET /api/health` (public, no JWT)
- **Rule / Invariant:** Returns `200` with `{"status":"UP","timestamp":"<ISO-8601 Z>"}` using UTC clock.
- **Test:** `HealthAndDocsIT#healthReturnsUpWithUtcTimestamp`

### REQ-001-2: OpenAPI & Swagger UI at `/docs`
- **Contract:** `GET /docs`, `GET /v3/api-docs`
- **Rule / Invariant:** OpenAPI JSON exposes `bearerAuth` HTTP Bearer JWT security scheme; Swagger UI is reachable at `/docs`.
- **Test:** `HealthAndDocsIT#swaggerDocsAndOpenApiJsonAreAccessible`

### REQ-001-3: Uniform Error Envelope on Validation Errors
- **Contract:** All endpoints (`api/tomato-openapi.yaml` `Error` schema)
- **Rule / Invariant:** Validation failures return `400` with `{"code":"VALIDATION_ERROR","message":"...","details":{...}}`.
- **Test:** `EvalActorsIT#evalActorsInvalidRequestReturnsValidationErrorEnvelope`

### REQ-001-4: JWT Authentication (401 Envelope)
- **Contract:** Protected endpoints
- **Rule / Invariant:** Missing or invalid JWT returns `401` with `{"code":"UNAUTHORIZED","message":"...","details":null}` via custom Spring Security entry point.
- **Test:** `SecurityRbacIT#protectedEndpointRejectsMissingAndInvalidJwtWith401Envelope`

### REQ-001-5: Role-Based Access Control (403 Envelope)
- **Contract:** Role-restricted endpoints (`@PreAuthorize`)
- **Rule / Invariant:** Valid JWT with insufficient role returns `403` with `{"code":"FORBIDDEN","message":"...","details":null}`; matching role succeeds.
- **Test:** `SecurityRbacIT#protectedEndpointRejectsWrongRoleWith403Envelope`

### REQ-001-6: Eval Actors Hook Disabled by Default
- **Contract:** `POST /api/eval/actors`
- **Rule / Invariant:** Returns `403 FORBIDDEN` when `EVAL_HOOKS_ENABLED=false` (default in `application.yml`).
- **Test:** `EvalActorsDisabledIT#evalActorsReturns403WhenDisabled`

### REQ-001-7: Eval Actors Hook Enabled Returns Exact Contract Shape
- **Contract:** `POST /api/eval/actors`
- **Rule / Invariant:** Seeds actors in PostgreSQL with BCrypt-hashed random password, defaults `rider_capacity` to `2` when omitted, and returns exact `{riders:[{id,token,capacity}], restaurants:[{id,token}], customers:[{id,token}]}` with signed JWTs.
- **Test:** `EvalActorsIT#evalActorsSeedsActorsAndReturnsValidJwtTokens`

### REQ-001-8: Flyway Schema Validation & Partial Unique Indexes
- **Contract:** `V1__init_schema.sql` + Hibernate `ddl-auto=validate`
- **Rule / Invariant:** Boots cleanly against PostgreSQL 16 (Testcontainers) and creates `uq_dispatch_one_pending_per_order` and `uq_dispatch_one_accepted_per_order`.
- **Test:** `EvalActorsIT#contextLoadsWithFlywaySchemaValidation`
