# ADR 004: Raw-Body HMAC Payment Webhook Verification

## Context
Order acceptance must be gated on a verified payment webhook (`POST /api/payments/webhook`). Attackers may forge payloads, mutate JSON whitespace/fields, replay captured webhooks, or deliver duplicates.

## Decision
- Capture the **exact raw request body bytes** via a dedicated wrapper/controller input stream before JSON parsing.
- Parse `X-Signature: t=<unix>,v1=<hex>`, reject stale timestamps (`|now - t| > 300s`) with `401 WEBHOOK_REPLAY`, and compare `HMAC-SHA256(PAYMENT_WEBHOOK_SECRET, "<t>.<raw body>")` using constant-time `MessageDigest.isEqual`.
- Deduplicate events via `INSERT INTO payment_webhook_events(event_id, ...) ON CONFLICT DO NOTHING`; duplicates return `200` with no side effects.
- Verify `data.amount == order.total_minor` before marking `payments.status = 'SUCCEEDED'` and `orders.payment_status = 'SUCCEEDED'`.

## Consequences
- **Positive:** Defeats tampering, timing attacks, replay attacks, and duplicate webhook delivery.
- **Negative:** Slightly more careful servlet handling to avoid reading the input stream twice.

## Alternatives Rejected
- **Re-serializing parsed JSON before HMAC:** Breaks whenever whitespace or key ordering differs from the sender's raw payload.
