---
name: close-change
description: Finalize a completed TDD slice by updating living specs, logs, walkthrough notes, and preparing a clean commit.
---

# Skill: close-change

1. Confirm `.tests-locked` does not exist and all relevant tests pass.
2. **Contract & Eval-Hook Check:** Verify every endpoint/field matches `api/tomato-openapi.yaml` (and `/docs` once backend is running). Confirm relevant eval hooks still match exact shapes (`POST /api/eval/actors`, `GET /api/riders/{id}/offers` filtering `expires_at > now()`, `POST /api/payments/webhook`, Order JSON `id`/`status`/`total`).
3. Update/create `specs/<capability>.md` with every verified `REQ-<NNN>-<n>` and its exact passing `Test:` method reference.
4. Mark all items complete in `changes/<NNN>-<name>/plan.md` (or `slice.md`).
5. Append a concise entry to `docs/ai-usage-log.md` (what AI generated, any bugs/missteps caught, human checks performed).
6. Append exact class/method pointers and interview Q&A bullets to `docs/walkthrough-notes.md`.
7. Check `git status`, scan staged changes for secrets, and commit with a clear conventional commit message (`feat(<module>): ...`). Once live deploy exists (Day 2+), deploy and run the affected endpoint check against the **live HTTPS URL**.
