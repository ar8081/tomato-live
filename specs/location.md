# Rider Locations Specification (`004-rider-locations`)

### REQ-004-1: Valid Rider Ping Updates Redis GEO, `last_seen`, and Online Flag
- **Contract:** `POST /api/riders/{id}/location` (`api/tomato-openapi.yaml`)
- **Rule / Invariant:** Returns `200` with `{rider_id, lat, lng, recorded_at}` (UTC ISO-8601 `Z`). Writes `GEOADD riders:geo lng lat riderId`, `ZADD riders:last_seen epochMs riderId`, and sets `actors.is_online = true` only on offline→online transition (`AND is_online <> ?`).
- **Test:** `RiderLocationIT#validPingStoresGeoLastSeenAndMarksOnline`

### REQ-004-2: Location Ping Auth & RBAC
- **Contract:** `POST /api/riders/{id}/location`
- **Rule / Invariant:** Missing/invalid JWT returns `401 UNAUTHORIZED`. Another rider, `CUSTOMER`, or `RESTAURANT` returns `403 FORBIDDEN`. `ADMIN` may update an existing rider (else `404 NOT_FOUND`).
- **Test:** `RiderLocationIT#locationPingEnforcesAuthAndOwnership`

### REQ-004-3: Coordinate Validation Envelope
- **Contract:** `POST /api/riders/{id}/location`
- **Rule / Invariant:** `lat` outside `[-90, 90]`, `lng` outside `[-180, 180]`, or missing fields return `400 VALIDATION_ERROR`.
- **Test:** `RiderLocationIT#invalidCoordinatesReturn400ValidationError`

### REQ-004-4: Nearest Online Rider Query Sorted by Distance & Freshness-Filtered
- **Contract:** `LocationPort#findNearestOnlineRiders(lat, lng, radiusKm, limit)`
- **Rule / Invariant:** Uses `GEOSEARCH` ascending + batched `ZMSCORE` on `riders:last_seen`; excludes riders older than `offline-threshold-seconds` (default `60s`) or outside radius.
- **Test:** `RiderLocationIT#nearestOnlineRidersSortedAndFiltersStaleRiders`

### REQ-004-5: Offline Eviction Removes Stale Riders from Redis and DB
- **Contract:** `LocationPort#evictOfflineRiders()` (scheduled every `15s` via `OfflineRiderSweeper`)
- **Rule / Invariant:** Removes stale members from `riders:last_seen` and `riders:geo`, sets `actors.is_online = false`, and leaves fresh riders untouched.
- **Test:** `RiderLocationIT#evictOfflineRidersRemovesStaleAndKeepsFresh`
