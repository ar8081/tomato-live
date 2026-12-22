---
name: write-plan
description: Produce a minimal, ordered implementation plan at changes/<NNN>-<name>/plan.md before TDD begins.
---

# Skill: write-plan

1. Read `changes/<NNN>-<name>/spec.md`, `AGENTS.md`, and relevant ADRs from `docs/context-map.md`.
2. Copy `changes/_templates/plan.md` to `changes/<NNN>-<name>/plan.md`.
3. List exact files to create/modify while respecting one-way module boundaries (no cross-module JPA entity references).
4. Keep changes strictly scoped to the slice — no speculative abstractions or unrelated refactors.
5. Confirm plan with the user before starting `build-tdd`.
