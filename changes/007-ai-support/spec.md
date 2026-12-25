# Spec: 007-ai-support

Anchored to `api/tomato-openapi.yaml`, `docs/adr/006-pluggable-ai-tool-calling.md`, and `docs/domain-model.md` §3 (`delay_classifications`).

## Requirements

### REQ-007-1: Grounded Answer & Tool Trace for Existing Order
- **Given:** An authenticated owning customer (or restaurant/assigned rider/`ADMIN`) and a real order in PostgreSQL.
- **When:** They call `POST /api/support/ask` with `{"order_id": "<id>", "question": "Where is my order?"}`.
- **Then:** Returns `200` with `grounded: true`, `order_id`, `delay_reason`, `provider` (`"deterministic-fallback"` when `LLM_PROVIDER=none`), non-empty `answer` referencing the real status, and `tool_calls` containing `get_order_status`, `get_order_timeline`, and `get_delay_analysis`.
- **Test:** `SupportAskIT#askReturnsGroundedAnswerAndToolCallsForExistingOrder`

### REQ-007-2: Non-Existent Order Never Hallucinates Status
- **Given:** An authenticated caller and an unknown UUID `order_id`.
- **When:** They call `POST /api/support/ask`.
- **Then:** Returns `200` with `grounded: true`, `delay_reason: "NONE"`, `answer` explicitly stating the order was not found (no fabricated status or ETA), and `get_order_status` output containing `found: false`.
- **Test:** `SupportAskIT#askHandlesMissingOrderWithoutHallucinating`

### REQ-007-3: Authorization Checked Before Tools Execute
- **Given:** An order belonging to Customer A.
- **When:** Customer B calls `POST /api/support/ask` with Customer A's `order_id` (or unauthenticated caller calls the endpoint).
- **Then:** Customer B gets `403 FORBIDDEN` (and no `delay_classifications` row is written); unauthenticated gets `401 UNAUTHORIZED`.
- **Test:** `SupportAskIT#askEnforcesAuthAndOwnershipBeforeToolsRun`

### REQ-007-4: Delay Classifier Distinguishes Real Delay Reasons & Persists Evidence
- **Given:** Orders in distinct real states: unpaid `PLACED`, `ACCEPTED` past prep threshold, `READY` with no rider & zero offers, `READY` with expired offer(s), `PICKED_UP` with offline rider, and `PICKED_UP` with online rider far from destination.
- **When:** `POST /api/support/ask` runs delay analysis on each.
- **Then:** Returns exact `delay_reason` (`PAYMENT_PENDING`, `RESTAURANT_PREP_DELAY`, `NO_RIDER_AVAILABLE`, `DISPATCH_TIMEOUT_RETRY`, `RIDER_OFFLINE`, `TRAFFIC_OR_DISTANCE`) and persists matching rows in `delay_classifications` with evidence JSON.
- **Test:** `SupportAskIT#delayClassifierIdentifiesAndPersistsAllReasons`

### REQ-007-5: `order_id: null` & Validation Envelope
- **Given:** Missing/blank `question` returns `400 VALIDATION_ERROR`; `order_id: null` with a valid question returns `200` with `grounded: true`, `order_id: null`, `delay_reason: "NONE"`, `tool_calls: []` asking for an order ID without fabricating order state.
- **Test:** `SupportAskIT#askValidatesQuestionAndHandlesNullOrderId`

## Invariants & Security Checks
- Rule 1: Exact OpenAPI contract (`SupportAskRequest`, `SupportAskResponse`, `SupportToolCall`, `DelayReason`).
- Rule 9: One-way boundaries via narrow ports (`OrderSupportPort`, `DispatchHistoryPort`, `LocationPort`).
- Rule 10: Every factual claim comes strictly from DB/Redis tool output.
- Rule 11: Uniform error envelope on `400`/`401`/`403`.
- Rule 12: Zero hardcoded LLM API keys.

## Database / Redis Changes
- Flyway migration: `None` (`delay_classifications` already exists in `V1__init_schema.sql`).
- Redis keys: reads `riders:geo` / `riders:last_seen` via `LocationPort`.
