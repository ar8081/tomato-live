# Async Dispatch Specification (`005-async-dispatch`)

### REQ-005-1: Async Stream Consume Creates Single Pending Offer for Nearest Free Online Rider
- **Contract:** Redis Stream `stream:dispatch` → consumer group `dispatch-group` (`DispatchStreamConsumer`)
- **Rule / Invariant:** `READY` transition never assigns inline. Consumer calls `DispatchService#tryCreateOffer` and creates at most one `PENDING` offer (guarded by `uq_dispatch_one_pending_per_order`) with DB-clock `expires_at = now() + interval`. Acknowledges without `XDEL`.
- **Test:** `DispatchLifecycleIT#readyOrderCreatesAsyncOfferForNearestFreeRider`

### REQ-005-2: `GET /api/riders/{id}/offers` Filters by DB Clock & Enforces Auth
- **Contract:** `GET /api/riders/{id}/offers` (`api/tomato-openapi.yaml`)
- **Rule / Invariant:** Returns `200 {"offers":[{"offer_id","order_id"}]}` filtering `status = 'PENDING' AND expires_at > now()` using PostgreSQL `now()`. Missing JWT → `401 UNAUTHORIZED`; other rider/customer/restaurant → `403 FORBIDDEN`.
- **Test:** `DispatchLifecycleIT#listOffersFiltersExpiredByDbClockAndEnforcesAuth`

### REQ-005-3: Accept Offer Assigns Order, Increments Capacity, and Publishes `rider_assigned`
- **Contract:** `POST /api/riders/{id}/offers/{offerId}/accept`
- **Rule / Invariant:** Locks `dispatch_offers → orders → actors` (`FOR UPDATE`), atomically sets offer `ACCEPTED`, order `assigned_rider_id`, and increments `active_order_count`; publishes `rider_assigned` JSON to `order:events:<orderId>` after commit.
- **Test:** `DispatchLifecycleIT#acceptOfferAssignsOrderIncrementsCapacityAndPublishesEvent`

### REQ-005-4: Post-Timeout Accept Rejected with `409 OFFER_EXPIRED`
- **Contract:** `POST /api/riders/{id}/offers/{offerId}/accept`
- **Rule / Invariant:** Checks `expires_at > now()` using PostgreSQL clock (never `Instant.now()`). Late accepts return `409 OFFER_EXPIRED` even before the sweeper ticks.
- **Test:** `DispatchLifecycleIT#lateAcceptAfterExpiryReturns409OfferExpired`

### REQ-005-5: Timeout Sweeper Expires Stale Offer & Re-Dispatches Next Nearest Rider
- **Contract:** `DispatchService#sweepExpiredOffers()` + `DispatchTimeoutSweeper` (every `5s`)
- **Rule / Invariant:** Atomically marks expired `PENDING` offers `EXPIRED` and re-enqueues `{orderId, attempt + 1}` to `stream:dispatch` after commit, excluding previously offered riders.
- **Test:** `DispatchLifecycleIT#timeoutSweeperExpiresAndRedispatchesNextRider`

### REQ-005-6: Expanding Radius Search (`3 → 6 → 10 km`) & No-Rider Resilience
- **Contract:** `DispatchService#tryCreateOffer(orderId, attempt)`
- **Rule / Invariant:** Searches `3 → 6 → 10 km` via `LocationPort`, filters capacity via `ActorPort#findAvailableRiderIds`, and returns `false` cleanly when no free online rider is within `10 km`.
- **Test:** `DispatchLifecycleIT#expandingRadiusFindsFartherRiderAndHandlesNoRiders`

### REQ-005-7 (G1): Concurrent Duplicate Accept on Same Offer Wins Exactly Once
- **Contract:** `POST /api/riders/{id}/offers/{offerId}/accept`
- **Rule / Invariant:** 8 simultaneous accepts yield 1 `200`, 7 `409 OFFER_NOT_PENDING`, `active_order_count == 1`, and 1 `ACCEPTED` row.
- **Test:** `DispatchRaceIT#concurrentAcceptSameOfferWinsExactlyOnce`

### REQ-005-8 (G1): Concurrent Accepts for Two Orders on Capacity-1 Rider Allow Only One
- **Contract:** `POST /api/riders/{id}/offers/{offerId}/accept`
- **Rule / Invariant:** 2 simultaneous accepts on a `capacity = 1` rider yield 1 `200`, 1 `409 CAPACITY_EXCEEDED`, `active_order_count == 1`, and 1 unassigned order.
- **Test:** `DispatchRaceIT#concurrentAcceptExceedingRiderCapacityAllowsOnlyOne`

### REQ-005-9 (G1): Competing Workers & Second Accept Never Double Assign
- **Contract:** `uq_dispatch_one_pending_per_order` + row locks + `uq_dispatch_one_accepted_per_order`
- **Rule / Invariant:** 4 parallel `tryCreateOffer` calls produce 1 `PENDING` row; second accept on an assigned order returns `409 ORDER_ALREADY_ASSIGNED`; direct SQL duplicate `ACCEPTED` fails with `DuplicateKeyException`.
- **Test:** `DispatchRaceIT#parallelWorkersAndSecondAcceptNeverDoubleAssign`
