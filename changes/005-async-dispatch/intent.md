# Intent: 005-async-dispatch

- **Date:** 2026-12-24
- **Milestone / Rubric ID:** M4 (Async Dispatch) + G1 (Parallel Race Integration Tests)
- **Modules Touched:** `dispatch`, `order` (narrow `OrderDispatchPort`), `identity` (narrow `ActorPort` capacity query)
- **OpenAPI Endpoints Touched:** `GET /api/riders/{id}/offers`, `POST /api/riders/{id}/offers/{offerId}/accept`

## Problem
When a restaurant marks an order `READY`, it publishes `{orderId, attempt}` to Redis Stream `stream:dispatch`. Today nothing consumes that stream, riders have no way to view or accept offers, timed-out offers never re-dispatch, and there is no proof under parallel concurrency that double assignment, capacity overrun, and post-timeout accepts are impossible.

## Goal
Implement the asynchronous Redis Streams dispatch consumer (`dispatch-group`), expanding-radius nearest-online-rider matching (`3 → 6 → 10 km`), DB-clock 30-second offer expiry filtering & timeout sweeper with retry, and strictly serialized PostgreSQL row-locked `acceptOffer` (`dispatch_offers → orders → actors`) backed by partial unique indexes. Prove every invariant with real Testcontainers G1 race tests.

## In Scope
- Consumer group `dispatch-group` reading `stream:dispatch` asynchronously and creating `PENDING` offers (`expires_at = now() + timeout`).
- `GET /api/riders/{id}/offers` returning only `status = 'PENDING' AND expires_at > now()` (PostgreSQL clock).
- `POST /api/riders/{id}/offers/{offerId}/accept` implementing the exact deterministic lock protocol (`dispatch_offers → orders → actors`) and publishing `rider_assigned` to Redis Pub/Sub channel `order:events:<orderId>` after commit.
- Timeout sweeper marking expired `PENDING` offers `EXPIRED` and re-enqueuing `orderId` (`attempt + 1`) to `stream:dispatch` to offer the next nearest free online rider (excluding previously offered riders).
- G1 race integration tests against real PostgreSQL 16 + Redis 7 (Testcontainers).

## Out of Scope (Non-Goals)
- SSE HTTP gateway & ETA math (Slice `006-live-tracking-sse`).
- AI delay classification endpoint (Slice `007-ai-support`).
- Rate limiting filter (Slice `008-rate-limiting`).
- Reject endpoint (not in `api/tomato-openapi.yaml`).

## Key Walkthrough Question
How does `acceptOffer` mathematically guarantee zero double assignment, zero capacity overrun, and zero late post-timeout accepts even across multiple app replicas and skewed application clocks?
