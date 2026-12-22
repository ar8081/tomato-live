---
name: write-intent
description: Draft a focused slice intent document at changes/<NNN>-<name>/intent.md before writing specs or code.
---

# Skill: write-intent

1. Read `docs/context-map.md` to locate only the relevant sections of `docs/prd.md`, `docs/domain-model.md`, and `api/tomato-openapi.yaml`.
2. **Choose template by slice risk:**
   - **Low-risk slices** (`001`, `004`, `006`, `008`): copy `changes/_templates/slice.md` to `changes/<NNN>-<name>/slice.md` (combines intent, `REQ-<NNN>-<n>`, and mini TDD plan into one review gate — skip separate `write-spec` / `write-plan`).
   - **Critical high-risk slices** (`002-orders`, `003-payment`, `005-dispatch`, `007-ai-support`): copy `changes/_templates/intent.md` to `changes/<NNN>-<name>/intent.md` and proceed through `write-spec` → `write-plan`.
3. Keep the slice small, vertical, and independently testable with clear non-goals.
4. Confirm every endpoint listed exists verbatim in `api/tomato-openapi.yaml`.
5. Ask the user to confirm before moving to the next stage.
