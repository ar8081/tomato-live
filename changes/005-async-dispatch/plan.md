# Plan: 005-async-dispatch

## Ordered Implementation Steps
- [x] 1. Add narrow ports (`OrderDispatchPort` in `order`, `findAvailableRiderIds` in `identity.ActorPort`)
- [x] 2. Red tests (`DispatchLifecycleIT`, `DispatchRaceIT`) — confirm real failures before locking
- [x] 3. Create `.tests-locked`
- [x] 4. Implement `dispatch` module (`DispatchDtos`, `DispatchService`, `DispatchController`, `DispatchStreamConsumer`, `DispatchTimeoutSweeper`)
- [x] 5. Run `./mvnw verify -Dmaven.repo.local=D:\.m2\repository` until Green
- [x] 6. Remove `.tests-locked` & refactor if needed
- [x] 7. Close slice (`specs/dispatch.md`, `docs/ai-usage-log.md`, `docs/walkthrough-notes.md`, `README.md`, commit & push `feat/005-async-dispatch`)

## Files to Create / Modify
- `backend/src/main/java/com/tomato/identity/ActorPort.java`
- `backend/src/main/java/com/tomato/identity/ActorPortService.java`
- `backend/src/main/java/com/tomato/order/OrderDispatchPort.java`
- `backend/src/main/java/com/tomato/order/OrderService.java`
- `backend/src/main/java/com/tomato/dispatch/DispatchDtos.java`
- `backend/src/main/java/com/tomato/dispatch/DispatchService.java`
- `backend/src/main/java/com/tomato/dispatch/DispatchController.java`
- `backend/src/main/java/com/tomato/dispatch/DispatchStreamConsumer.java`
- `backend/src/main/java/com/tomato/dispatch/DispatchTimeoutSweeper.java`
- `backend/src/test/java/com/tomato/DispatchLifecycleIT.java`
- `backend/src/test/java/com/tomato/DispatchRaceIT.java`

## Risks & Rollback Notes
- Stream consumer loop must shut down cleanly on Spring context close (`SmartLifecycle`) and ignore `BUSYGROUP` on restart.
- `DispatchTimeoutSweeper` must publish re-dispatch messages only after DB commit so the consumer does not collide with the still-`PENDING` row.
- Ensure `OrderStateMachineIT` (which reads `stream:dispatch` after `READY` transition) remains green — read test behavior carefully!

## Verification Commands
```powershell
cd backend
./mvnw verify -Dmaven.repo.local=D:\.m2\repository
```
