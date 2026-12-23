# Intent: 002-orders-state-machine

- **Date:** 2026-12-23
- **Branch:** `feat/002-orders-state-machine`
- **Milestone / Rubric ID:** M2 (15 pts — Order State Machine & Idempotency)
- **Modules Touched:** `order` (new), `identity` (narrow `ActorPort` + `SecurityUtils`)
- **OpenAPI Endpoints Touched:** `POST /api/orders`, `GET /api/orders/{id}`, `POST /api/orders/{id}/status`

## Problem
Customers need to create orders safely under retries/concurrency without creating duplicate orders. Restaurants, riders, and customers need strict role-checked transitions with an immutable history log, and transitioning to `READY` must notify dispatch asynchronously without assigning riders inside the HTTP request thread.

## Goal
Implement the `order` module supporting idempotent order creation (`Idempotency-Key` + SHA-256 hash + DB unique constraint), role-checked reads, the full order state machine gated on `payment_status = SUCCEEDED` for `PLACED → ACCEPTED`, immutable `order_status_history`, and after-commit publishing to Redis Stream `stream:dispatch` when an order becomes `READY`.

## In Scope
- `POST /api/orders` (integer paise `total`, `PENDING` payment record created atomically)
- `GET /api/orders/{id}` (ownership/role checked)
- `POST /api/orders/{id}/status` (legal transitions, cancel rules, `order_status_history`, Redis Stream `XADD` on `READY`)
- Narrow `OrderPaymentPort` for Slice `003` (`payment`) — no cross-module JPA entity refs

## Out of Scope (Non-Goals)
- Payment webhook endpoint (`003-payment-webhook`)
- Dispatch consumer worker & offers (`005-async-dispatch`)
- SSE tracking fanout (`006-live-tracking-sse`)

## Key Walkthrough Question
How does `Idempotency-Key` prevent duplicate orders even under simultaneous parallel retries, and why does `ACCEPTED → READY` publish to Redis Streams **after DB commit** instead of assigning a rider inline?
