# Intent: 007-ai-support

- **Date:** 2026-12-25
- **Milestone / Rubric ID:** M7 (Grounded AI Support & Ops Delay Classification)
- **Modules Touched:** `support`, `order` (narrow `OrderSupportPort`), `dispatch` (narrow `DispatchHistoryPort`), `payment` (narrow `PaymentSummaryPort`), `location` (`LocationPort#isRiderOnline`)
- **OpenAPI Endpoints Touched:** `POST /api/support/ask`

## Problem
Customers asking *"where is my order?"* or *"why is it late?"* must never receive hallucinated statuses or ETAs. Ops also need a deterministic, evidence-backed delay classification stored in `delay_classifications`. And the service must work reliably even when `LLM_PROVIDER=none` (no external API key) or during an LLM outage.

## Goal
Implement `POST /api/support/ask` with pre-tool authorization checks, three read-only grounded tools (`get_order_status`, `get_order_timeline`, `get_delay_analysis`), deterministic DB/Redis delay classification persisted to `delay_classifications`, and a pluggable `LlmClient` with automatic fallback to `deterministic-fallback`.

## In Scope
- `POST /api/support/ask` matching `SupportAskRequest` / `SupportAskResponse` verbatim.
- Pre-tool ownership/role authorization (`403 FORBIDDEN` for unrelated callers, `401 UNAUTHORIZED` unauthenticated).
- Honest non-existent order handling (explicitly states not found, never invents status or ETA).
- Deterministic delay classifier covering all 7 `DelayReason` enum values + persisting evidence JSON to `delay_classifications`.
- Pluggable `LlmClient` interface + `DeterministicLlmClient` (`deterministic-fallback`) + automatic fallback on provider error.

## Out of Scope (Non-Goals)
- Hardcoded external LLM keys or ungrounded free-form chat responses.
- Modifying order/dispatch state from AI tools (strictly read-only).

## Key Walkthrough Question
How do you guarantee the AI support endpoint can never hallucinate an order status or leak another customer's order data, even when the LLM provider is down?
