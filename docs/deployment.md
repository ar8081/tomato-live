# Live HTTPS Deployment Guide — Tomato Live

Goal: deploy Tomato Live publicly over HTTPS (verified in incognito mode through **January 31, 2027**).

## Option A — Render (Blueprint, ~10 minutes)
1. Push `main` to GitHub (all PRs #1–#9 merged).
2. Go to [render.com](https://render.com) → **New → Blueprint** → connect `ar8081/tomato-live`.
3. Render reads [render.yaml](../render.yaml) and provisions:
   - `tomato-live-db` (PostgreSQL 16)
   - `tomato-live-redis` (Redis-compatible Key Value)
   - `tomato-live-api` (Docker build from `backend/Dockerfile`, health check `/api/health`)
4. **One manual env var check:**
   - Set **`PAYMENT_WEBHOOK_SECRET`** in `tomato-live-api` Environment (never commit this value).
   - **Important for JDBC URL:** Render's `connectionString` starts with `postgres://...`; Spring Boot JDBC expects **`jdbc:postgresql://<host>:<port>/<db>`**. If startup logs show a JDBC URL format error, replace `DB_URL` with `jdbc:postgresql://<host>:5432/tomato_live` using the database's Internal Host from the Render dashboard!
   - Confirm **`JWT_SECRET`** is >= 32 characters (Render's `generateValue: true` generates a strong random secret automatically).
   - Keep **`EVAL_HOOKS_ENABLED=true`** during evaluation so judges can seed actors via `POST /api/eval/actors`.
5. Wait for **Live** status (~3–4 min on first Docker build).

## Option B — Railway (~5 minutes)
1. Go to [railway.app](https://railway.app) → **New Project → Deploy from GitHub repo** (`ar8081/tomato-live`).
2. Add **PostgreSQL** and **Redis** plugins in the same project.
3. On the API service, set **Root Directory = `backend`** (auto-detects `backend/Dockerfile`).
4. Set environment variables:
   - `DB_URL=jdbc:postgresql://${{Postgres.PGHOST}}:${{Postgres.PGPORT}}/${{Postgres.PGDATABASE}}`
   - `DB_USERNAME=${{Postgres.PGUSER}}`
   - `DB_PASSWORD=${{Postgres.PGPASSWORD}}`
   - `REDIS_HOST=${{Redis.REDISHOST}}`
   - `REDIS_PORT=${{Redis.REDISPORT}}`
   - `REDIS_PASSWORD=${{Redis.REDISPASSWORD}}`
   - `JWT_SECRET=<random 48+ char string>`
   - `PAYMENT_WEBHOOK_SECRET=<your webhook secret>`
   - `EVAL_HOOKS_ENABLED=true`
   - `LLM_PROVIDER=none`
   - `RATE_LIMIT_ENABLED=true`
   - `RATE_LIMIT_REQUESTS_PER_MINUTE=120`
5. Generate a public HTTPS domain under **Settings → Networking**.

## Incognito Verification Checklist (Run Before Submitting!)
Replace `<LIVE_URL>` with your deployed `https://...` URL:

```powershell
# 1. Health check
curl.exe -i "<LIVE_URL>/api/health"

# 2. Swagger UI & OpenAPI JSON (open /docs in an incognito browser tab too!)
curl.exe -I "<LIVE_URL>/docs"
curl.exe -s "<LIVE_URL>/v3/api-docs" | Select-Object -First 1

# 3. Smoke-test G2 simulator against live URL (smaller burst for free tier)
$env:PAYMENT_WEBHOOK_SECRET = "<your-live-webhook-secret>"
node scripts/simulate.mjs --base-url "<LIVE_URL>" --riders 25 --orders 40 --duration-sec 30
```

## Notes for Free-Tier Stability
- Render free web services sleep after 15 minutes of inactivity (~30–50s cold start). Open `<LIVE_URL>/api/health` once before your walkthrough call so it's warm!
- Redis free Key Value is ephemeral — riders restore `riders:geo` automatically on their next 5s ping.
- **Never commit** `.env`, `JWT_SECRET`, `DB_PASSWORD`, or `PAYMENT_WEBHOOK_SECRET`.
