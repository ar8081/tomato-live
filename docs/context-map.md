# Context Map — What to Read for Each Stage & Slice

Load only the sections listed here to stay focused and contract-accurate.

| Slice / Stage | Docs & ADRs to Read | OpenAPI Paths |
|---|---|---|
| `001-bootstrap-and-auth` | `AGENTS.md`, `docs/adr/001-modular-monolith.md`, `docs/domain-model.md` §3 (`actors`) | `/api/health`, `/api/eval/actors` |
| `002-orders-state-machine` | `docs/domain-model.md` §2 & §3 (`orders`, `order_status_history`, `idempotency_keys`), `docs/prd.md` §4.1 | `/api/orders`, `/api/orders/{id}`, `/api/orders/{id}/status` |
| `003-payment-webhook` | `docs/adr/004-payment-webhook-security.md`, `docs/domain-model.md` §3 (`payments`, `payment_webhook_events`), `docs/prd.md` §4.2 | `/api/payments/webhook` |
| `004-rider-locations` | `docs/adr/003-redis-geo-and-offline-detection.md`, `docs/domain-model.md` §4 (`riders:geo`, `riders:last_seen`) | `/api/riders/{id}/location` |
| `005-async-dispatch` | `docs/adr/002-dispatch-concurrency-and-late-accept.md`, `docs/domain-model.md` §3 (`dispatch_offers`) & §5 (locking SQL) | `/api/riders/{id}/offers`, `/api/riders/{id}/offers/{offerId}/accept` |
| `006-live-tracking-sse` | `docs/adr/005-sse-tracking-and-eta.md`, `docs/domain-model.md` §4 (`order:events:<id>`) | `/api/orders/{id}/track` |
| `007-ai-support` | `docs/adr/006-pluggable-ai-tool-calling.md`, `docs/domain-model.md` §3 (`delay_classifications`), `docs/prd.md` §4.8 | `/api/support/ask` |
| `008-rate-limiting` | `AGENTS.md`, `docs/domain-model.md` §4 (`ratelimit:*`) | *(cross-cutting filter, `429 RATE_LIMITED`)* |
| `009-simulator-and-deploy` | `docs/prd.md` §3, `ARCHITECTURE.md`, `docs/deployment.md` | All endpoints |
