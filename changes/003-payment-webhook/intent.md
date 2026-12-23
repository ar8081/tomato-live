# Intent: 003-payment-webhook

- **Date:** 2026-12-23
- **Branch:** `feat/003-payment-webhook` (stacked on `feat/002-orders-state-machine`)
- **Milestone / Rubric ID:** M6 (10 pts — Signed, Replay-Safe, Idempotent Payment Webhook)
- **Modules Touched:** `payment` (new; depends only on `common` and `order`)
- **OpenAPI Endpoints Touched:** `POST /api/payments/webhook`

## Problem
Order acceptance (`PLACED → ACCEPTED`) must only happen after a genuinely signed payment provider webhook confirms payment. Without raw-body HMAC verification, timestamp replay checks, event deduplication, and amount matching, attackers or retries could forge or double-process payments.

## Goal
Implement `POST /api/payments/webhook` reading exact raw request body bytes, verifying `X-Signature: t=<unix>,v1=<hex HMAC-SHA256(secret, "<t>.<raw body>")>` in constant time (`MessageDigest.isEqual`), rejecting stale timestamps (`|now - t| > 300s`), deduplicating by event `id` (`payment_webhook_events` PK), validating `data.amount == order.total_minor`, and updating both `payments` and `orders.payment_status` (via `OrderPaymentPort`).

## In Scope
- Raw-body HMAC-SHA256 signature verification + constant-time compare
- Replay window rejection (`|now - t| > replayWindowSeconds`, default 300s)
- Idempotent deduplication via `payment_webhook_events` (`ON CONFLICT DO NOTHING`)
- `payment.succeeded` / `payment.failed` handling + amount check
- End-to-end verification that `PLACED → ACCEPTED` fails before webhook and succeeds after

## Out of Scope
- Real external payment gateway SDK / refunds / split payments

## Key Walkthrough Question
Why must HMAC-SHA256 be computed over the **exact raw request body bytes** (never re-serialized JSON), why `MessageDigest.isEqual`, and how do the replay window and `payment_webhook_events` table stop replay vs duplicate delivery?
