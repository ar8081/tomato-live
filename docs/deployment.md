# Deployment Guide — Tomato Live (AWS EC2 + Docker Compose + Caddy)

Live deployment runs on a single **Ubuntu 24.04/26.04 EC2 instance** (`t3.small`, 2 GB RAM + 2 GB swap) using [docker-compose.prod.yml](../docker-compose.prod.yml) and [Caddyfile](../Caddyfile).

- **Public URL:** `https://13.207.45.118.sslip.io`
- **Swagger UI:** `https://13.207.45.118.sslip.io/docs`
- **OpenAPI JSON:** `https://13.207.45.118.sslip.io/v3/api-docs`
- **Health Check:** `https://13.207.45.118.sslip.io/api/health`

## Services & Ports
Only ports **`80`** and **`443`** are exposed publicly (via Caddy). PostgreSQL (`5432`), Redis (`6379`), and the Spring Boot API (`8080`) stay strictly internal on the Docker bridge network.

| Service | Image / Build | Purpose |
|---|---|---|
| `caddy` | `caddy:2-alpine` | Automatic Let's Encrypt HTTPS + reverse proxy (`flush_interval -1` for unbuffered SSE) |
| `api` | `./backend/Dockerfile` | Java 21 + Spring Boot 3.4 modular monolith (non-root runtime) |
| `postgres` | `postgres:16-alpine` | ACID source of truth (orders, payments, dispatch offers, Flyway V1) |
| `redis` | `redis:7-alpine` | GEO index, `last_seen` ZSET, `stream:dispatch`, Pub/Sub, rate limiting |

## Security Group Inbound Rules
- `22/tcp` (SSH) — restrict to **My IP**
- `80/tcp` (HTTP) — `0.0.0.0/0` (Let's Encrypt challenge + HTTPS redirect)
- `443/tcp` (HTTPS) — `0.0.0.0/0`

## Server Setup & Deploy
```bash
# 1. Clone repo on the server
git clone https://github.com/ar8081/tomato-live.git /opt/tomato-live
cd /opt/tomato-live

# 2. Create .env (chmod 600 — never commit!)
# Populate DB_USERNAME, DB_PASSWORD, JWT_SECRET (>= 32 chars),
# PAYMENT_WEBHOOK_SECRET, EVAL_HOOKS_ENABLED=true,
# LLM_PROVIDER=none, RATE_LIMIT_ENABLED=true, RATE_LIMIT_REQUESTS_PER_MINUTE=600,
# SITE_ADDRESS=<public-ip>.sslip.io

# 3. Build and start stack
sudo docker compose -f docker-compose.prod.yml up -d --build
sudo docker compose -f docker-compose.prod.yml ps
```

## Smoke-Test & G2 Simulator Check
```powershell
curl.exe -i "https://13.207.45.118.sslip.io/api/health"
curl.exe -I "https://13.207.45.118.sslip.io/docs"

$env:PAYMENT_WEBHOOK_SECRET = "<your-webhook-secret>"
node scripts/simulate.mjs --base-url "https://13.207.45.118.sslip.io" --riders 100 --orders 300 --duration-sec 120
```

## Maintenance
- **Update deploy:** `cd /opt/tomato-live && git pull && sudo docker compose -f docker-compose.prod.yml up -d --build api`
- **Logs:** `sudo docker compose -f docker-compose.prod.yml logs -f api`
- **After evaluation ends (post Jan 31, 2027):** stop or terminate the EC2 instance in AWS Console to avoid ongoing billing.
