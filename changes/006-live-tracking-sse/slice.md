# Slice: 006-live-tracking-sse *(Compact template for low-risk slices)*

- **Date:** 2026-12-25
- **Milestone / Rubric ID:** M5 (Live Tracking SSE & Updating ETA)
- **Modules Touched:** `tracking`, `order` (narrow `OrderTrackingPort` + `OrderStatusChangedEvent`), `location` (`RiderLocationUpdatedEvent`), `identity` (`SecurityConfig` async dispatch permit), `common` (`GlobalExceptionHandler` JSON content-type on `ApiException`)
- **OpenAPI Endpoints Touched:** `GET /api/orders/{id}/track`

## Intent & Scope
- **Goal:** Stream real-time order updates (`snapshot`, `status_updated`, `rider_assigned`, `rider_location`) with Haversine `eta_seconds` over Server-Sent Events (`text/event-stream`) backed by Redis Pub/Sub channel `order:events:<orderId>`.
- **Out of Scope:** WebSockets, frontend map rendering, AI delay classification (Slice `007-ai-support`), rate limiting (Slice `008-rate-limiting`).
- **Walkthrough Question:** Why use Server-Sent Events + a shared `RedisMessageListenerContainer` Pub/Sub channel instead of WebSockets or polling, and how does `location`/`order` publish updates to `tracking` without breaking one-way module boundaries?

## Requirements & Planned Tests

### REQ-006-1: Immediate `snapshot` Event with Exact `TrackingEvent` Schema
- **Contract / Invariant:** `GET /api/orders/{id}/track` returns `200 text/event-stream` and emits `event: snapshot` containing `{event, order_id, status, assigned_rider_id, rider_location, eta_seconds, timestamp}` (UTC ISO-8601 `Z`). For terminal orders (`DELIVERED` / `CANCELLED`), emits `snapshot` and closes cleanly.
- **Test:** `TrackingSseIT#trackEmitsInitialSnapshotAndClosesForTerminalOrder`

### REQ-006-2: Live Authorization & Error Envelope
- **Contract / Invariant:** Missing/invalid JWT returns `401 UNAUTHORIZED`; unrelated customer/rider/restaurant returns `403 FORBIDDEN`; unknown order ID returns `404 NOT_FOUND`. Error responses return JSON `ApiError` even when client sends `Accept: text/event-stream`.
- **Test:** `TrackingSseIT#trackEnforcesAuthOwnershipAndNotFound`

### REQ-006-3: Live `status_updated`, `rider_assigned`, and `rider_location` Fanout via Redis Pub/Sub
- **Contract / Invariant:** While subscribed to `GET /api/orders/{id}/track`, rider GPS pings (`POST /api/riders/{id}/location`) for an active order (`READY`/`PICKED_UP`), `rider_assigned` Pub/Sub messages, and `POST /api/orders/{id}/status` transitions (`PICKED_UP`, `DELIVERED`) push live SSE events to the stream, closing cleanly on `DELIVERED`.
- **Test:** `TrackingSseIT#trackStreamsLiveStatusAndRiderLocationEvents`

### REQ-006-4: Haversine ETA Computation Decreases as Rider Moves Closer
- **Contract / Invariant:** `EtaCalculator#computeEtaSeconds` computes Haversine distance (`rider → restaurant → customer` when `READY`; `rider → customer` when `PICKED_UP`) divided by `tomato.tracking.eta-avg-speed-kmh` (default `25` km/h), returning integer seconds `>= 0` (or `null` when rider location is unavailable or order is not in `READY`/`PICKED_UP`).
- **Test:** `TrackingSseIT#etaCalculatorComputesAndDecreasesEtaAsRiderApproaches`

## Mini TDD Plan
- [x] 1. Write Red tests (`TrackingSseIT`) + minimal `EtaCalculator` stub — confirm real failures
- [x] 2. Create `.tests-locked`
- [x] 3. Implement `OrderTrackingPort`, Spring domain events (`OrderStatusChangedEvent`, `RiderLocationUpdatedEvent`), `tracking` module (`TrackingDtos`, `EtaCalculator`, `TrackingEventPublisher`, `TrackingSseService`, `TrackingController`, `RedisPubSubConfig`), `SecurityConfig` `DispatcherType.ASYNC` permit
- [x] 4. Run `mvn verify "-Dmaven.repo.local=D:\.m2\repository"` until Green
- [x] 5. Remove `.tests-locked` & refactor if needed
- [x] 6. Close slice (`specs/tracking.md`, `docs/ai-usage-log.md`, `docs/walkthrough-notes.md`, `README.md`, commit & push `feat/006-live-tracking-sse`)

## Verification
```powershell
mvn -f backend/pom.xml verify "-Dmaven.repo.local=D:\.m2\repository"
```
