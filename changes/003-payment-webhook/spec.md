# Spec: 003-payment-webhook

Anchored to `api/tomato-openapi.yaml`, `docs/adr/004-payment-webhook-security.md`, and `docs/domain-model.md`.

## Requirements

### REQ-003-1: Valid Signed `payment.succeeded` Marks Order Paid & Unlocks Accept
- **Given:** Order in `PLACED` with `payment_status = PENDING` and `total = 25000`.
- **When:** `POST /api/payments/webhook` with valid `X-Signature: t=<now>,v1=<hex>` over `"<t>.<raw body>"` and matching `amount: 25000`.
- **Then:** Returns `200` `{"received": true, "duplicate": false}`, marks `payments.status = 'SUCCEEDED'` and `orders.payment_status = 'SUCCEEDED'`, and subsequent `PLACED → ACCEPTED` returns `200`.
- **Test:** `PaymentWebhookIT#validSignatureMarksOrderPaidAndUnlocksAccept`

### REQ-003-2: Tampered Body or Wrong Secret Rejected (401 `INVALID_SIGNATURE`)
- **Given:** Webhook request signed with wrong secret, malformed header, or body whitespace/field modified after signing.
- **When:** `POST /api/payments/webhook`
- **Then:** Returns `401` `{"code": "INVALID_SIGNATURE"}` and leaves `payment_status = PENDING`.
- **Test:** `PaymentWebhookIT#tamperedBodyAndWrongSecretReturn401InvalidSignature`

### REQ-003-3: Stale Timestamp Rejected (401 `WEBHOOK_REPLAY`)
- **Given:** Validly signed webhook whose `t` is older than `300s` (or >`300s` in the future).
- **When:** `POST /api/payments/webhook`
- **Then:** Returns `401` `{"code": "WEBHOOK_REPLAY"}` and leaves `payment_status = PENDING`.
- **Test:** `PaymentWebhookIT#staleTimestampReturns401WebhookReplay`

### REQ-003-4: Duplicate Event `id` Processed Idempotently
- **Given:** Already processed webhook event `id = evt_123`.
- **When:** Same event `id` is delivered again (with valid fresh signature).
- **Then:** Returns `200` `{"received": true, "duplicate": true}` without mutating payment/order state again.
- **Test:** `PaymentWebhookIT#duplicateEventIdReturns200Idempotently`

### REQ-003-5: Amount Mismatch Rejected Without Marking Paid
- **Given:** Order with `total = 25000`.
- **When:** Validly signed `payment.succeeded` webhook reports `amount = 100`.
- **Then:** Returns `400 VALIDATION_ERROR` and leaves `payment_status = PENDING` (does not persist dedup row).
- **Test:** `PaymentWebhookIT#amountMismatchReturns400AndDoesNotMarkPaid`

### REQ-003-6: `payment.failed` Marks Payment Failed
- **Given:** Order in `PLACED` with `payment_status = PENDING`.
- **When:** Validly signed `payment.failed` webhook arrives.
- **Then:** Returns `200`, marks `payments.status = 'FAILED'` and `orders.payment_status = 'FAILED'`, keeping `PLACED → ACCEPTED` rejected with `409 PAYMENT_REQUIRED`.
- **Test:** `PaymentWebhookIT#paymentFailedKeepsOrderUnacceptable`
