# ADR 002: Async Dispatch with Redis Streams & Pessimistic DB Locking

## Context
When an order transitions to `READY`, dispatch must offer the nearest free online rider asynchronously within seconds while guaranteeing zero double assignment, strict rider capacity limits, and rejection of post-timeout accepts.

## Decision
- Transitioning an order to `READY` publishes `orderId` to **Redis Stream `stream:dispatch`** (consumed by a background consumer group `dispatch-group`), never assigning inline in the HTTP thread.
- Offer creation uses a DB partial unique index (`uq_dispatch_one_pending_per_order`) so parallel workers cannot create competing active offers for the same order.
- Offer acceptance runs inside **one PostgreSQL transaction** locking rows in deterministic order (`dispatch_offers` → `orders` → `actors`) with `SELECT ... FOR UPDATE`, checking `expires_at > now()` using the **PostgreSQL clock**, and backed by partial unique index `uq_dispatch_one_accepted_per_order`.
- A lightweight sweeper marks expired `PENDING` offers (`expires_at <= now()`) as `EXPIRED` and re-enqueues the order for the next nearest rider.

## Consequences
- **Positive:** Mathematically prevents double assignment and capacity overrun even across multiple app instances; immune to app-clock skew on late accepts.
- **Negative:** Slight row-lock contention on hot single-order accepts (negligible — only the order being accepted is locked).

## Alternatives Rejected
- **In-memory locks (`synchronized` / `ReentrantLock`):** Fails across multiple JVM instances.
- **Redis-only assignment lock:** Risk of split-brain with PostgreSQL source of truth.
