---
name: write-spec
description: Turn an approved intent into testable requirements at changes/<NNN>-<name>/spec.md anchored to api/tomato-openapi.yaml.
---

# Skill: write-spec

1. Read `changes/<NNN>-<name>/intent.md` and the exact referenced paths/schemas in `api/tomato-openapi.yaml` and `docs/domain-model.md`.
2. Copy `changes/_templates/spec.md` to `changes/<NNN>-<name>/spec.md`.
3. Write numbered requirements `### REQ-<NNN>-<n>` using Given/When/Then plus exact HTTP status, fields, and `ErrorCode`.
4. Include edge cases (auth/RBAC, idempotency, concurrency, invalid state, expiry, missing resources) and cite applicable rules from `AGENTS.md`.
5. Name planned JUnit test methods up front; ask user confirmation before `write-plan`.
