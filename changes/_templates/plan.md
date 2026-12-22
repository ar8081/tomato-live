# Plan: <NNN>-<slice-name>

## Ordered Implementation Steps
- [ ] 1. Migration / domain records / repository interfaces
- [ ] 2. Red tests (JUnit 5 + Testcontainers) — verify failure before locking
- [ ] 3. Create `.tests-locked`
- [ ] 4. Minimal production code to turn tests Green
- [ ] 5. Remove `.tests-locked` and refactor for clarity
- [ ] 6. Update `specs/<capability>.md`, `docs/ai-usage-log.md`, `docs/walkthrough-notes.md`

## Files to Create / Modify
- `backend/src/main/java/com/tomato/...`
- `backend/src/test/java/com/tomato/...`

## Risks & Rollback Notes
- ...

## Verification Commands
```powershell
cd backend
./mvnw verify -Dmaven.repo.local=D:\.m2\repository
```
