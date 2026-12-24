# Spec: 005-async-dispatch

Anchored to `api/tomato-openapi.yaml`, `docs/domain-model.md` §3 & §5, and `docs/adr/002-dispatch-concurrency-and-late-accept.md`.

## Requirements

### REQ-005-1: Async Stream Consume Creates Single Pending Offer for Nearest Free Online Rider
- **Given:** An order is `READY` with no assigned rider, and online riders exist within `3 → 6 → 10 km` with `active_order_count < capacity`.
- **When:** `{orderId, attempt}` is published to Redis Stream `stream:dispatch` (e.g., via `ACCEPTED → READY`).
- **Then:** The `dispatch-group` consumer creates exactly one `PENDING` row in `dispatch_offers` for the nearest free online rider with `expires_at` set using PostgreSQL `now() + interval`, never blocks the `READY` HTTP thread, and ignores duplicate messages via `uq_dispatch_one_pending_per_order`.
- **Test:** `DispatchLifecycleIT#readyOrderCreatesAsyncOfferForNearestFreeRider`

### REQ-005-2: `GET /api/riders/{id}/offers` Filters by DB Clock & Enforces Auth
- **Given:** A rider has one fresh `PENDING` offer (`expires_at > now()`) and one expired `PENDING` offer (`expires_at <= now()`).
- **When:** The rider calls `GET /api/riders/{id}/offers`.
- **Then:** Returns `200 {"offers": [{"offer_id": "...", "order_id": "..."}]}` containing only the fresh offer. Another rider/customer/restaurant gets `403 FORBIDDEN`; missing JWT gets `401 UNAUTHORIZED`.
- **Test:** `DispatchLifecycleIT#listOffersFiltersExpiredByDbClockAndEnforcesAuth`

### REQ-005-3: Accept Offer Assigns Order, Increments Capacity, and Publishes `rider_assigned`
- **Given:** A fresh `PENDING` offer for a `READY`, unassigned order and a rider with `active_order_count < capacity`.
- **When:** The rider calls `POST /api/riders/{id}/offers/{offerId}/accept`.
- **Then:** Returns `200 {"offer_id","order_id","rider_id","status":"ACCEPTED"}`; atomically sets offer `ACCEPTED` (`responded_at = now()`), order `assigned_rider_id`, and increments rider `active_order_count`; publishes `rider_assigned` JSON to Redis Pub/Sub `order:events:<orderId>` after commit.
- **Test:** `DispatchLifecycleIT#acceptOfferAssignsOrderIncrementsCapacityAndPublishesEvent`

### REQ-005-4: Post-Timeout Accept Rejected with `409 OFFER_EXPIRED`
- **Given:** A `PENDING` offer whose `expires_at <= now()` in PostgreSQL (even before the timeout sweeper has run).
- **When:** The rider calls `POST /api/riders/{id}/offers/{offerId}/accept`.
- **Then:** Returns `409 OFFER_EXPIRED`, leaves order unassigned, and does not increment `active_order_count`.
- **Test:** `DispatchLifecycleIT#lateAcceptAfterExpiryReturns409OfferExpired`

### REQ-005-5: Timeout Sweeper Expires Stale Offer & Re-Dispatches Next Nearest Rider
- **Given:** Rider A's `PENDING` offer has expired (`expires_at <= now()`), the order is still `READY` and unassigned, and Rider B is online and free.
- **When:** `DispatchService#sweepExpiredOffers()` runs.
- **Then:** Rider A's offer is marked `EXPIRED`, `stream:dispatch` receives `{orderId, attempt: 2}`, and the consumer offers the order to Rider B (excluding Rider A).
- **Test:** `DispatchLifecycleIT#timeoutSweeperExpiresAndRedispatchesNextRider`

### REQ-005-6: Expanding Radius Search (`3 → 6 → 10 km`) & No-Rider Resilience
- **Given:** No free online rider is within `3 km`, but one free online rider is at `5 km` (or none within `10 km`).
- **When:** Dispatch attempts to create an offer.
- **Then:** Expands to `6 km` and offers the `5 km` rider; if no rider exists within `10 km`, creates no offer and does not crash or throw.
- **Test:** `DispatchLifecycleIT#expandingRadiusFindsFartherRiderAndHandlesNoRiders`

### REQ-005-7 (G1): Concurrent Duplicate Accept on Same Offer Wins Exactly Once
- **Given:** One fresh `PENDING` offer.
- **When:** 8 threads simultaneously call `POST /api/riders/{id}/offers/{offerId}/accept`.
- **Then:** Exactly 1 returns `200`, the remaining 7 return `409 OFFER_NOT_PENDING`, `active_order_count == 1`, and only 1 `ACCEPTED` offer exists.
- **Test:** `DispatchRaceIT#concurrentAcceptSameOfferWinsExactlyOnce`

### REQ-005-8 (G1): Concurrent Accepts for Two Orders on Capacity-1 Rider Allow Only One
- **Given:** A rider with `capacity = 1` holds two fresh `PENDING` offers for two different `READY` orders.
- **When:** Both accepts fire simultaneously.
- **Then:** Exactly 1 returns `200`, the other returns `409 CAPACITY_EXCEEDED`, `active_order_count == 1` (`<= capacity`), and the losing order remains unassigned.
- **Test:** `DispatchRaceIT#concurrentAcceptExceedingRiderCapacityAllowsOnlyOne`

### REQ-005-9 (G1): Competing Workers & Offers Guarantee Zero Double Assignment
- **Given:** One `READY` order and 4 parallel dispatch calls (plus an attempted second `ACCEPTED` insert).
- **When:** Workers race to create offers and accept.
- **Then:** Partial unique index `uq_dispatch_one_pending_per_order` guarantees at most 1 `PENDING` offer; `uq_dispatch_one_accepted_per_order` + row locks guarantee at most 1 `ACCEPTED` offer; attempting to accept a second offer on an already-assigned order returns `409 ORDER_ALREADY_ASSIGNED`.
- **Test:** `DispatchRaceIT#parallelWorkersAndSecondAcceptNeverDoubleAssign`

## Invariants & Security Checks
- Rule 1: Exact OpenAPI contract (`GET /api/riders/{id}/offers`, `POST /api/riders/{id}/offers/{offerId}/accept`).
- Rule 2: Async dispatch only via Redis Stream `stream:dispatch`.
- Rule 3: Deterministic DB row locks `dispatch_offers → orders → actors` + partial unique indexes.
- Rule 4: Atomic capacity check & increment inside same transaction.
- Rule 5: PostgreSQL `now()` for expiry check, never `Instant.now()`.
- Rule 9: No cross-module JPA entity references.
- Rule 11: Uniform error envelope `{code, message, details}`.

## Edge Cases
- Unknown offer ID → `404 NOT_FOUND`.
- Offer belongs to a different rider → `403 FORBIDDEN`.
- Already accepted/expired/cancelled offer → `409 OFFER_NOT_PENDING`.
- Order cancelled or picked up before accept → `409 INVALID_STATE_TRANSITION`.
- Order already assigned to another rider → `409 ORDER_ALREADY_ASSIGNED`.

## Database / Redis Changes
- Flyway migration: `None` (`dispatch_offers` and both partial unique indexes already exist in `V1__init_schema.sql`).
- Redis keys: `stream:dispatch` (consumer group `dispatch-group`), `order:events:<orderId>` (Pub/Sub `rider_assigned`).
