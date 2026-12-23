# Spec: 002-orders-state-machine

Anchored to `api/tomato-openapi.yaml` and `docs/domain-model.md`.

## Requirements

### REQ-002-1: Create Order Computes Integer Paise Total & Returns Exact Shape
- **Given:** Authenticated `CUSTOMER` and valid `restaurant_id`, `items`, `delivery_location`, and unique `Idempotency-Key`.
- **When:** `POST /api/orders`
- **Then:** Returns `201` with `id`, `status: "PLACED"`, `total` (sum of `quantity * unit_price` as integer paise), `payment_status: "PENDING"`, `customer_id`, `restaurant_id`, `items`, `restaurant_location`, `delivery_location`, UTC `created_at`/`updated_at`. Persists `orders`, `payments` (`PENDING`), `order_status_history` (`null -> PLACED`), and `idempotency_keys`.
- **Test:** `OrderLifecycleIT#createOrderReturnsPlacedWithPaiseTotalAndHistory`

### REQ-002-2: Duplicate `Idempotency-Key` Same Payload Returns Original Order
- **Given:** Existing order created by customer C with key K and payload P.
- **When:** Customer C calls `POST /api/orders` again with key K and identical payload P.
- **Then:** Returns `200` with the exact same order `id` and creates no duplicate row in `orders`.
- **Test:** `OrderIdempotencyIT#sameKeySamePayloadReturnsOriginalOrder`

### REQ-002-3: Duplicate `Idempotency-Key` Different Payload Returns 409
- **Given:** Existing order created by customer C with key K and payload P1.
- **When:** Customer C calls `POST /api/orders` with key K and modified payload P2.
- **Then:** Returns `409` with `{"code": "IDEMPOTENCY_CONFLICT"}`.
- **Test:** `OrderIdempotencyIT#sameKeyDifferentPayloadReturns409Conflict`

### REQ-002-4: Parallel Duplicate `POST /api/orders` Creates Exactly 1 Order
- **Given:** 5 threads simultaneously send `POST /api/orders` with the same customer JWT, key K, and payload P.
- **When:** Requests race concurrently against PostgreSQL.
- **Then:** All succeed (`201` or `200`), all return the exact same order `id`, and DB contains exactly 1 row in `orders`.
- **Test:** `OrderIdempotencyIT#parallelDuplicateCreateCreatesSingleOrder`

### REQ-002-5: Missing `Idempotency-Key` Header Returns 400
- **Given:** Authenticated `CUSTOMER` omitting `Idempotency-Key`.
- **When:** `POST /api/orders`
- **Then:** Returns `400` with `{"code": "VALIDATION_ERROR"}`.
- **Test:** `OrderIdempotencyIT#missingIdempotencyKeyReturns400`

### REQ-002-6: Read Order Enforces Ownership / Role
- **Given:** Order owned by customer C1 and restaurant R1.
- **When:** Customer C2 calls `GET /api/orders/{id}`.
- **Then:** Returns `403 FORBIDDEN`. C1, R1, and `ADMIN` receive `200`. Unknown ID returns `404 NOT_FOUND`.
- **Test:** `OrderLifecycleIT#getOrderEnforcesOwnershipAndNotFound`

### REQ-002-7: `PLACED → ACCEPTED` Blocked Until Payment Succeeds
- **Given:** Order in `PLACED` with `payment_status = PENDING`.
- **When:** Restaurant calls `POST /api/orders/{id}/status` with `{"status": "ACCEPTED"}`.
- **Then:** Returns `409 PAYMENT_REQUIRED`. Once `payment_status = SUCCEEDED`, returns `200` and records `PLACED -> ACCEPTED` in `order_status_history`.
- **Test:** `OrderStateMachineIT#acceptRequiresSucceededPayment`

### REQ-002-8: `ACCEPTED → READY` Publishes Async Job to Redis Stream `stream:dispatch`
- **Given:** Order in `ACCEPTED`.
- **When:** Restaurant calls `POST /api/orders/{id}/status` with `{"status": "READY"}`.
- **Then:** Returns `200` with `status: "READY"`, `assigned_rider_id: null` (never assigns inline), and Redis Stream `stream:dispatch` contains an entry with `orderId = <id>`.
- **Test:** `OrderStateMachineIT#readyTransitionPublishesToDispatchStreamWithoutInlineAssign`

### REQ-002-9: Full Legal Lifecycle & Cancellation Rules
- **Given:** Order transitions `PLACED → ACCEPTED → READY → PICKED_UP → DELIVERED` (assigned rider performs pickup/delivery) and another order cancels from `PLACED`/`ACCEPTED`/`READY`.
- **When:** Illegal transitions are attempted (skipping states, cancelling after `PICKED_UP` or `DELIVERED`, or wrong role).
- **Then:** Legal transitions return `200` and append to `order_status_history`; illegal transitions return `409 INVALID_STATE_TRANSITION`; wrong role returns `403 FORBIDDEN`.
- **Test:** `OrderStateMachineIT#legalLifecycleAndIllegalTransitions`
