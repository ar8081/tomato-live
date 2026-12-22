# ADR 005: Server-Sent Events (SSE) with Redis Pub/Sub Fanout & Haversine ETA

## Context
Customers need live order tracking (status, rider location, updating ETA). Communication is strictly server-to-client once subscribed, and live deployments must work reliably behind standard HTTPS reverse proxies.

## Decision
- Expose `GET /api/orders/{id}/track` returning `text/event-stream` (`SseEmitter`).
- On subscribe, authorize caller, send an immediate `snapshot` event from DB/Redis state, then subscribe to **Redis Pub/Sub** channel `order:events:<orderId>` so updates work across multiple app instances.
- Compute ETA using Haversine distance (`rider → restaurant → customer` when `READY`; `rider → customer` when `PICKED_UP`) divided by configurable average city speed (default 25 km/h).
- Emit heartbeat comments every 15s and clean up emitters on disconnect, timeout, `DELIVERED`, or `CANCELLED`.

## Consequences
- **Positive:** Native HTTP/HTTPS compatibility, automatic browser/client reconnect, minimal framing overhead, clean horizontal fanout via Pub/Sub.
- **Negative:** Unidirectional (fits tracking perfectly; riders still push locations over standard HTTP `POST`).

## Alternatives Rejected
- **WebSockets:** Unnecessary bidirectional complexity for read-only customer tracking.
- **Client polling:** Higher latency and wasted DB/Redis traffic.
