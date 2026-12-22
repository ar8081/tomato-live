# AI Usage Log — Tomato Live

Chronological record of AI-assisted work, tools/skills used, issues caught, and human verification performed.

## Day 1 — 2026-12-22 (AI-DLC Foundation & Contract Lock)
- **Tools used:** Antigravity CLI (`/plan` mode), solo AI-DLC skills (`write-intent`, `write-spec`, `write-plan`, `build-tdd`, `close-change`).
- **Generated / scaffolded:**
  - `.gitignore`, `.env.example`
  - `AGENTS.md` (pinned stack, module boundaries, 12 unbreakable rules)
  - `specs/README.md`, `changes/_templates/{intent,spec,plan}.md`, 5 skills under `.agents/skills/`
  - `docs/prd.md`, `docs/domain-model.md`, `docs/adr/001..006`, `docs/context-map.md`
  - `api/tomato-openapi.yaml` (OpenAPI 3.1 source of truth)
  - `ARCHITECTURE.md`, `README.md`, `docs/walkthrough-notes.md`
- **What we caught & fixed before committing:**
  - Local runbook contained a contest test webhook secret literal → added `TODO-AI-DLC.md` to `.gitignore` so zero secret literals enter git history.
  - Local JDK on `PATH` is Java 25 while target stack is Java 21 LTS, and Docker Desktop is not yet installed → flagged as Day 2 prerequisites with `D:`-drive install commands to keep `C:` drive free.
- **Human verification:** Reviewed plan artifact (`day1-implementation-plan.md`), confirmed OpenAPI field names & lock ordering before initial Day 1 commit.
