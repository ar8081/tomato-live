# Plan: 007-ai-support

## Ordered Implementation Steps
- [x] 1. Add narrow read-only ports (`OrderSupportPort` + `OrderStatusHistoryRepository` query in `order`, `DispatchHistoryPort` in `dispatch`, `isRiderOnline` in `location.LocationPort`)
- [x] 2. Red tests (`SupportAskIT`) + minimal `SupportService` stub — confirm real failures
- [x] 3. Create `.tests-locked`
- [x] 4. Implement `support` module (`SupportDtos`, `DelayReason`, `LlmClient`, `DeterministicLlmClient`, `DelayClassifier`, `SupportTools`, `SupportService`, `SupportController`)
- [x] 5. Run `mvn verify "-Dmaven.repo.local=D:\.m2\repository"` until Green
- [x] 6. Remove `.tests-locked` & refactor if needed
- [x] 7. Close slice (`specs/support.md`, `docs/ai-usage-log.md`, `docs/walkthrough-notes.md`, `README.md`, commit & push `feat/007-ai-support`)

## Files to Create / Modify
- `backend/src/main/java/com/tomato/location/LocationPort.java`
- `backend/src/main/java/com/tomato/location/RiderLocationService.java`
- `backend/src/main/java/com/tomato/order/OrderStatusHistoryRepository.java`
- `backend/src/main/java/com/tomato/order/OrderSupportPort.java`
- `backend/src/main/java/com/tomato/order/OrderService.java`
- `backend/src/main/java/com/tomato/dispatch/DispatchHistoryPort.java`
- `backend/src/main/java/com/tomato/dispatch/DispatchService.java`
- `backend/src/main/java/com/tomato/support/*`
- `backend/src/test/java/com/tomato/SupportAskIT.java`

## Verification Commands
```powershell
mvn -f backend/pom.xml verify "-Dmaven.repo.local=D:\.m2\repository"
```
