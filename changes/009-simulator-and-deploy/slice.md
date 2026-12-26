# Slice: 009-simulator-and-deploy

- **Date:** 2026-12-26
- **Milestone / Rubric ID:** G2 (100-rider, 200–300 order simulator) + Live HTTPS Deploy Prep + Walkthrough Guide
- **Files Added:** `backend/Dockerfile`, `backend/.dockerignore`, `render.yaml`, `docs/deployment.md`, `scripts/simulate.mjs`, `docs/interview-master-guide.md`

## Intent & Scope
- **Goal:** Provide a reproducible G2 load/invariant simulator (zero extra dependencies, Node.js 20+), a production multi-stage Java 21 Dockerfile + Render Blueprint for live HTTPS deployment (through Jan 31, 2027), and a complete 20-minute interview master guide.
- **Out of Scope:** Modifying backend business logic (all 11/11 OpenAPI endpoints + 49/49 ITs are already merged on `main`).

## Verification Checklist
- [x] `backend/Dockerfile` multi-stage Java 21 LTS, non-root runtime, zero secrets, respects `PORT`/`SERVER_PORT`
- [x] `render.yaml` Blueprint wiring Postgres 16 + Redis + API env vars (`sync: false` for secrets)
- [x] `scripts/simulate.mjs` drives 100 moving riders + 200–300 orders over ~2 min, asserts zero double assignment, zero capacity overrun, idempotency, webhook HMAC/dedup, SSE snapshots, and grounded AI support
- [x] `docs/deployment.md` & `docs/interview-master-guide.md` complete
- [ ] Run `scripts/simulate.mjs` against running local/live instance and record real throughput/latency numbers
- [ ] Deploy live HTTPS URL (Render/Railway) using `docs/deployment.md` and verify incognito before submitting
