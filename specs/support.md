# Grounded AI Support Specification (`007-ai-support`)

### REQ-007-1: Grounded Answer & Tool Trace for Existing Order
- **Contract:** `POST /api/support/ask` (`api/tomato-openapi.yaml`)
- **Rule / Invariant:** Returns `200` with `grounded: true`, `order_id`, `delay_reason`, `provider` (`"deterministic-fallback"` when `LLM_PROVIDER=none`), grounded `answer` citing real status, and `tool_calls` (`get_order_status`, `get_order_timeline`, `get_delay_analysis`).
- **Test:** `SupportAskIT#askReturnsGroundedAnswerAndToolCallsForExistingOrder`

### REQ-007-2: Non-Existent Order Never Hallucinates Status
- **Contract:** `POST /api/support/ask`
- **Rule / Invariant:** Returns `200`, `grounded: true`, `delay_reason: "NONE"`, explicit not-found message, and `get_order_status` output with `found: false`.
- **Test:** `SupportAskIT#askHandlesMissingOrderWithoutHallucinating`

### REQ-007-3: Authorization Checked Before Tools Execute
- **Contract:** `POST /api/support/ask`
- **Rule / Invariant:** Missing/invalid JWT returns `401 UNAUTHORIZED`; unrelated caller returns `403 FORBIDDEN` without running tools or writing `delay_classifications`.
- **Test:** `SupportAskIT#askEnforcesAuthAndOwnershipBeforeToolsRun`

### REQ-007-4: Delay Classifier Distinguishes Real Delay Reasons & Persists Evidence
- **Contract:** `DelayClassifier#classifyAndPersist` + `delay_classifications` table
- **Rule / Invariant:** Deterministically classifies `PAYMENT_PENDING`, `RESTAURANT_PREP_DELAY`, `NO_RIDER_AVAILABLE`, `DISPATCH_TIMEOUT_RETRY`, `RIDER_OFFLINE`, `TRAFFIC_OR_DISTANCE`, and `NONE` using real DB/Redis evidence and persists `evidence_json`.
- **Test:** `SupportAskIT#delayClassifierIdentifiesAndPersistsAllReasons`

### REQ-007-5: `order_id: null` & Validation Envelope
- **Contract:** `POST /api/support/ask`
- **Rule / Invariant:** Blank question returns `400 VALIDATION_ERROR`; `order_id: null` returns `200` with `grounded: true`, `tool_calls: []`, asking for an order ID without inventing state.
- **Test:** `SupportAskIT#askValidatesQuestionAndHandlesNullOrderId`
