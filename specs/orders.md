# Orders & State Machine Specification (`002-orders-state-machine`)

### REQ-002-1: Create Order Computes Integer Paise Total & Returns Exact Shape
- **Contract:** `POST /api/orders` (requires `Idempotency-Key`)
- **Rule / Invariant:** Computes `total` in integer minor units (`long` paise), creates `orders` (`PLACED`, `PENDING`), `payments` (`PENDING`), `order_status_history`, and `idempotency_keys` atomically.
- **Test:** `OrderLifecycleIT#createOrderReturnsPlacedWithPaiseTotalAndHistory`

### REQ-002-2: Duplicate `Idempotency-Key` Same Payload Returns Original Order
- **Contract:** `POST /api/orders`
- **Rule / Invariant:** Same `(customer_id, idempotency_key)` and identical SHA-256 request hash returns `200` with original order ID (no duplicate row).
- **Test:** `OrderIdempotencyIT#sameKeySamePayloadReturnsOriginalOrder`

### REQ-002-3: Duplicate `Idempotency-Key` Different Payload Returns 409
- **Contract:** `POST /api/orders`
- **Rule / Invariant:** Mismatched SHA-256 hash returns `409 IDEMPOTENCY_CONFLICT`.
- **Test:** `OrderIdempotencyIT#sameKeyDifferentPayloadReturns409Conflict`

### REQ-002-4: Parallel Duplicate Create Creates Single Order
- **Contract:** `POST /api/orders`
- **Rule / Invariant:** DB `UNIQUE(customer_id, idempotency_key)` + `TransactionTemplate` replay guarantees 1 row under 5 concurrent threads.
- **Test:** `OrderIdempotencyIT#parallelDuplicateCreateCreatesSingleOrder`

### REQ-002-5: Missing `Idempotency-Key` Header Returns 400
- **Contract:** `POST /api/orders`
- **Rule / Invariant:** Missing header returns `400 VALIDATION_ERROR`.
- **Test:** `OrderIdempotencyIT#missingIdempotencyKeyReturns400`

### REQ-002-6: Read Order Enforces Ownership / Role
- **Contract:** `GET /api/orders/{id}`
- **Rule / Invariant:** Only customer, restaurant, assigned rider, or `ADMIN` may read; others get `403 FORBIDDEN`; unknown ID returns `404 NOT_FOUND`.
- **Test:** `OrderLifecycleIT#getOrderEnforcesOwnershipAndNotFound`

### REQ-002-7: `PLACED → ACCEPTED` Requires Succeeded Payment
- **Contract:** `POST /api/orders/{id}/status`
- **Rule / Invariant:** Rejects with `409 PAYMENT_REQUIRED` unless `payment_status == SUCCEEDED`.
- **Test:** `OrderStateMachineIT#acceptRequiresSucceededPayment`

### REQ-002-8: `ACCEPTED → READY` Publishes Async Dispatch Event
- **Contract:** `POST /api/orders/{id}/status`
- **Rule / Invariant:** Publishes `{orderId, attempt}` to Redis Stream `stream:dispatch` **after DB commit**; never assigns a rider inline.
- **Test:** `OrderStateMachineIT#readyTransitionPublishesToDispatchStreamWithoutInlineAssign`

### REQ-002-9: Legal Lifecycle & Cancellation Rules
- **Contract:** `POST /api/orders/{id}/status`
- **Rule / Invariant:** Enforces `PLACED → ACCEPTED → READY → PICKED_UP → DELIVERED` + cancel before `PICKED_UP`; decrements rider `active_order_count` on `DELIVERED`/`CANCELLED`; records immutable `order_status_history`.
- **Test:** `OrderStateMachineIT#legalLifecycleAndIllegalTransitions`
