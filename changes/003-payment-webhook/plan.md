# Plan: 003-payment-webhook

## Ordered Implementation Steps
- [x] 1. Red tests: `PaymentWebhookIT` (real Testcontainers Postgres 16 + Redis 7, random per-run webhook secret via `@DynamicPropertySource`).
- [x] 2. Run `mvn verify -Dit.test=PaymentWebhookIT` → confirmed Red failures (6/6 failed).
- [x] 3. Created `.tests-locked`.
- [x] 4. Implemented `payment` module (`PaymentWebhookDtos`, `WebhookSignatureVerifier`, `PaymentWebhookService`, `PaymentWebhookController`) + `NoResourceFoundException` -> `404` in `GlobalExceptionHandler`.
- [x] 5. Run full `mvn verify` → **23/23 GREEN (1m 09s)**.
- [x] 6. Removed `.tests-locked`, closed docs (`specs/payments.md`, `docs/ai-usage-log.md`, `docs/walkthrough-notes.md`, `README.md`), scanned secrets, committed, pushed, opened PR #3.

## Verification Command
```powershell
mvn -f "D:\Accio-test\backend\pom.xml" verify "-Dmaven.repo.local=D:\.m2\repository"
```
