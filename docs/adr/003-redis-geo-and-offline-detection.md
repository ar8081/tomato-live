# ADR 003: Redis GEO & Sorted-Set Offline Detection

## Context
100+ riders send location pings every ~5 seconds. Writing every ping to PostgreSQL creates unnecessary write amplification and expensive spatial queries. Riders silent for >60 seconds must be treated as offline.

## Decision
- Store live rider coordinates in **Redis GEO** (`riders:geo` via `GEOADD`) and ping timestamps in a **Redis ZSET** (`riders:last_seen` via `ZADD` scored by epoch ms).
- Query nearest candidates using `GEOSEARCH` with expanding radii (`3 → 6 → 10 km`), filtered by `last_seen >= now - 60_000ms` and PostgreSQL availability (`active_order_count < capacity`).
- Run a periodic cleanup task (every 10–15s) removing riders older than 60s from `riders:geo` and setting `is_online = false`.

## Consequences
- **Positive:** O(log N) in-memory updates/lookups, tiny fixed memory (one entry per rider), zero Postgres churn from location pings.
- **Negative:** Latest rider position is ephemeral across a full Redis flush (riders restore it on the next 5s ping).

## Alternatives Rejected
- **PostgreSQL/PostGIS row updates every 5s:** High WAL/index bloat for transient telemetry.
