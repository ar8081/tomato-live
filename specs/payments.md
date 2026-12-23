# Payment Webhook Specification (`003-payment-webhook`)

### REQ-003-1: Valid Signed `payment.succeeded` Marks Order Paid & Unlocks Accept
- **Contract:** `POST /api/payments/webhook`
- **Rule / Invariant:** Verifies `HMAC-SHA256(PAYMENT_WEBHOOK_SECRET, "<t>.<raw body>")` using constant-time `MessageDigest.isEqual`, marks `payments.status = 'SUCCEEDED'` and `orders.payment_status = 'SUCCEEDED'`, unlocking `PLACED → ACCEPTED`.
- **Test:** `PaymentWebhookIT#validSignatureMarksOrderPaidAndUnlocksAccept`

### REQ-003-2: Tampered Body or Wrong Secret Rejected
- **Contract:** `POST /api/payments/webhook`
- **Rule / Invariant:** Tampered raw body, wrong secret, or malformed `X-Signature` returns `401 INVALID_SIGNATURE`.
- **Test:** `PaymentWebhookIT#tamperedBodyAndWrongSecretReturn401InvalidSignature`

### REQ-003-3: Stale Timestamp Rejected (Replay Guard)
- **Contract:** `POST /api/payments/webhook`
- **Rule / Invariant:** `|now - t| > replayWindowSeconds` (default 300s) returns `401 WEBHOOK_REPLAY`.
- **Test:** `PaymentWebhookIT#staleTimestampReturns401WebhookReplay`

### REQ-003-4: Duplicate Event ID Deduplicated Idempotently
- **Contract:** `POST /api/payments/webhook`
- **Rule / Invariant:** `INSERT ... ON CONFLICT (event_id) DO NOTHING` returns `200 {"received": true, "duplicate": true}` without double processing.
- **Test:** `PaymentWebhookIT#duplicateEventIdReturns200Idempotently`

### REQ-003-5: Amount Mismatch Rejected Atomically
- **Contract:** `POST /api/payments/webhook`
- **Rule / Invariant:** `data.amount != order.total_minor` throws `400 VALIDATION_ERROR` and rolls back the dedup row so payment stays `PENDING`.
- **Test:** `PaymentWebhookIT#amountMismatchReturns400AndDoesNotMarkPaid`

### REQ-003-6: `payment.failed` Keeps Order Unacceptable
- **Contract:** `POST /api/payments/webhook`
- **Rule / Invariant:** Marks `payments` and `orders.payment_status` as `FAILED`; `PLACED → ACCEPTED` remains blocked with `409 PAYMENT_REQUIRED`.
- **Test:** `PaymentWebhookIT#paymentFailedKeepsOrderUnacceptable`
