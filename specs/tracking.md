# Live Tracking & ETA Specification (`006-live-tracking-sse`)

### REQ-006-1: Immediate `snapshot` Event with Exact `TrackingEvent` Schema
- **Contract:** `GET /api/orders/{id}/track` (`text/event-stream`, `api/tomato-openapi.yaml`)
- **Rule / Invariant:** Emits immediate `event: snapshot` containing `{event, order_id, status, assigned_rider_id, rider_location, eta_seconds, timestamp}` (UTC ISO-8601 `Z`). Terminal orders (`DELIVERED`, `CANCELLED`) emit `snapshot` and close cleanly.
- **Test:** `TrackingSseIT#trackEmitsInitialSnapshotAndClosesForTerminalOrder`

### REQ-006-2: Live Authorization & Error Envelope
- **Contract:** `GET /api/orders/{id}/track`
- **Rule / Invariant:** Missing/invalid JWT returns `401 UNAUTHORIZED`; unrelated caller returns `403 FORBIDDEN`; unknown order returns `404 NOT_FOUND` — always as JSON `ApiError` even with `Accept: text/event-stream`.
- **Test:** `TrackingSseIT#trackEnforcesAuthOwnershipAndNotFound`

### REQ-006-3: Live `status_updated`, `rider_assigned`, and `rider_location` Fanout via Redis Pub/Sub
- **Contract:** `order:events:<orderId>` → shared `RedisMessageListenerContainer` → `SseEmitter`
- **Rule / Invariant:** `location` and `order` publish immutable Spring events (`RiderLocationUpdatedEvent`, `OrderStatusChangedEvent` after commit) keeping one-way module boundaries. `TrackingEventPublisher` emits `rider_location` only for active orders (`READY`/`PICKED_UP`); terminal `status_updated` closes the emitter and unsubscribes. Heartbeat comment emitted every 15s.
- **Test:** `TrackingSseIT#trackStreamsLiveStatusAndRiderLocationEvents`

### REQ-006-4: Haversine ETA Computation Decreases as Rider Moves Closer
- **Contract:** `EtaCalculator#computeEtaSeconds`
- **Rule / Invariant:** Computes Haversine distance (`rider → restaurant → delivery` for `READY`; `rider → delivery` for `PICKED_UP`) divided by `tomato.tracking.eta-avg-speed-kmh` (default `25` km/h); returns `null` for other statuses.
- **Test:** `TrackingSseIT#etaCalculatorComputesAndDecreasesEtaAsRiderApproaches`
