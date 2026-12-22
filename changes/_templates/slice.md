# Slice: <NNN>-<slice-name> *(Compact template for low-risk slices)*

- **Date:** YYYY-MM-DD
- **Milestone / Rubric ID:** (e.g., M1, M3, M5, Bonus)
- **Modules Touched:** (e.g., `location`, `common`)
- **OpenAPI Endpoints Touched:** (exact `METHOD /path` from `api/tomato-openapi.yaml`)

## Intent & Scope
- **Goal:** One-sentence outcome statement.
- **Out of Scope:** What this slice intentionally skips.
- **Walkthrough Question:** One decision to explain out loud in the 20-min AI walkthrough.

## Requirements & Planned Tests
### REQ-<NNN>-1: <Short requirement>
- **Contract / Invariant:** (HTTP status, JSON fields, `ErrorCode`, rule from `AGENTS.md`)
- **Test:** `<TestClass>#<testMethod>`

## Mini TDD Plan
- [ ] 1. Migration / DTO / repository setup (if any)
- [ ] 2. Red tests (JUnit 5 + Testcontainers) — show real failure
- [ ] 3. Create `.tests-locked`
- [ ] 4. Minimal production code to pass (Green)
- [ ] 5. Remove `.tests-locked` & refactor
- [ ] 6. Close slice (`specs/`, `docs/ai-usage-log.md`, `docs/walkthrough-notes.md`, contract/live check)

## Verification
```powershell
cd backend
./mvnw verify -Dmaven.repo.local=D:\.m2\repository
```
