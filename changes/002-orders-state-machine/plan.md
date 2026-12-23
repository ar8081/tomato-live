# Plan: 002-orders-state-machine

## Ordered Implementation Steps
- [x] 1. Narrow `identity` port (`ActorPort`, `ActorSummary`) so `order` never imports `Actor` JPA entity.
- [x] 2. Red tests: `OrderLifecycleIT`, `OrderIdempotencyIT`, `OrderStateMachineIT` (Testcontainers Postgres 16 + Redis 7).
- [x] 3. Run `mvn verify` → verified Red failures (9/9 failed).
- [x] 4. Created `.tests-locked`.
- [x] 5. Implemented `order` module (`OrderStatus`, `PaymentStatus`, `OrderDtos`, entities, repos, `OrderStateMachine`, `DispatchStreamPublisher`, `OrderPaymentPort`, `OrderService`, `OrderController`).
- [x] 6. Run `mvn verify` → **17/17 GREEN (59s)**.
- [x] 7. Removed `.tests-locked`, closed slice docs (`specs/orders.md`, `docs/ai-usage-log.md`, `docs/walkthrough-notes.md`, `README.md`), committed, pushed, opened PR.

## Verification Command
```powershell
mvn -f "D:\Accio-test\backend\pom.xml" verify "-Dmaven.repo.local=D:\.m2\repository"
```
