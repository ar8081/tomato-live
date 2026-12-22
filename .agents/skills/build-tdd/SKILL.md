---
name: build-tdd
description: Execute strict solo TDD for a planned slice (Red -> lock tests -> Green -> unlock & refactor).
---

# Skill: build-tdd

1. **Red:** Write failing JUnit 5 tests (with Testcontainers PostgreSQL/Redis where DB or Redis behavior is tested — never H2) covering every `REQ-<NNN>-<n>` in `spec.md`.
2. Run tests and **show the real failure output** (confirm they fail for the right reason, not compilation typos).
3. **Lock:** Create empty file `.tests-locked` in the repo root. While `.tests-locked` exists, **do not edit test files** — fix production code to satisfy the tests. (If a genuine spec bug is found in a test, pause and ask the user first.)
4. **Green:** Implement the smallest, cleanest production code matching `AGENTS.md` and `api/tomato-openapi.yaml`. Run tests until green.
5. **Unlock & Refactor:** Delete `.tests-locked`, refactor duplicated/unclear code while keeping tests green, and ensure code is easy to explain in a 20-minute walkthrough.
