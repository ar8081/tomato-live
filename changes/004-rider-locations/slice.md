# Slice: 004-rider-locations *(Compact template for low-risk slices)*

- **Date:** 2026-12-24
- **Milestone / Rubric ID:** M3 (Rider Locations — Redis GEO + 60s offline ZSET)
- **Modules Touched:** `location`, `identity` (narrow `ActorPort` extension), `common` (`TomatoLiveApplication` scheduling)
- **OpenAPI Endpoints Touched:** `POST /api/riders/{id}/location`

## Intent & Scope
- **Goal:** Accept high-frequency rider GPS pings into Redis GEO (`riders:geo`) and `riders:last_seen` ZSET (zero per-ping Postgres coordinate writes), expose a narrow `LocationPort` for nearest online riders, and evict riders silent longer than `tomato.location.offline-threshold-seconds` (default `60s`).
- **Out of Scope:** Live SSE/PubSub broadcast to customers (Slice `006-live-tracking-sse`), rate limiting (Slice `008-rate-limiting`), dispatch offer matching (Slice `005-async-dispatch`).
- **Walkthrough Question:** Why store rider coordinates in Redis GEO + `riders:last_seen` ZSET instead of updating PostgreSQL rows on every 5-second ping?

## Requirements & Planned Tests

### REQ-004-1: Valid Rider Ping Updates Redis GEO, `last_seen`, and Online Flag
- **Contract / Invariant:** `POST /api/riders/{id}/location` with `{lat, lng}` returns `200` with exact `{rider_id, lat, lng, recorded_at}` (UTC ISO-8601 `Z`). Writes `GEOADD riders:geo lng lat riderId`, `ZADD riders:last_seen epochMs riderId`, and sets `actors.is_online = true` without adding any coordinate column/writes in Postgres.
- **Test:** `RiderLocationIT#validPingStoresGeoLastSeenAndMarksOnline`

### REQ-004-2: Location Ping Auth & RBAC
- **Contract / Invariant:** Unauthenticated request returns `401 UNAUTHORIZED`. A rider updating another rider's ID, or a `CUSTOMER`/`RESTAURANT` calling the endpoint, returns `403 FORBIDDEN`. `ADMIN` may update a rider's location (unknown or non-rider target returns `404 NOT_FOUND`).
- **Test:** `RiderLocationIT#locationPingEnforcesAuthAndOwnership`

### REQ-004-3: Coordinate Validation Envelope
- **Contract / Invariant:** `lat` outside `[-90, 90]`, `lng` outside `[-180, 180]`, or missing fields return `400 VALIDATION_ERROR` using the standard error envelope.
- **Test:** `RiderLocationIT#invalidCoordinatesReturn400ValidationError`

### REQ-004-4: Nearest Online Rider Query Sorted by Distance & Freshness-Filtered
- **Contract / Invariant:** `LocationPort#findNearestOnlineRiders(lat, lng, radiusKm, limit)` queries `riders:geo` with `GEOSEARCH`, excludes riders whose `riders:last_seen` score is older than `offline-threshold-seconds`, excludes riders outside radius, and returns results sorted by ascending distance.
- **Test:** `RiderLocationIT#nearestOnlineRidersSortedAndFiltersStaleRiders`

### REQ-004-5: Offline Eviction Removes Stale Riders from Redis and DB
- **Contract / Invariant:** `RiderLocationService#evictOfflineRiders()` removes members from `riders:last_seen` and `riders:geo` whose last ping is older than `offline-threshold-seconds`, sets `actors.is_online = false` for evicted riders, and leaves fresh riders online and searchable.
- **Test:** `RiderLocationIT#evictOfflineRidersRemovesStaleAndKeepsFresh`

## Mini TDD Plan
- [x] 1. Write Red tests (`RiderLocationIT`) against real Testcontainers Postgres 16 + Redis 7 — verify real failure
- [x] 2. Create `.tests-locked`
- [x] 3. Extend `ActorPort` (`setRiderOnline`, `markRidersOffline`) + add `location` module (`LocationDtos`, `LocationPort`, `RiderLocationService`, `RiderLocationController`, `OfflineRiderSweeper`) + enable scheduling
- [x] 4. Run `./mvnw verify -Dmaven.repo.local=D:\.m2\repository` until Green
- [x] 5. Remove `.tests-locked` & refactor if needed
- [x] 6. Close slice (`specs/location.md`, `docs/ai-usage-log.md`, `docs/walkthrough-notes.md`, `README.md`, commit & push `feat/004-rider-locations`)

## Verification
```powershell
cd backend
./mvnw verify -Dmaven.repo.local=D:\.m2\repository
```
