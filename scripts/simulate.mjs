#!/usr/bin/env node
/**
 * Tomato Live — G2 Load & Invariant Simulator (zero external dependencies, Node.js 20+).
 *
 * Drives 100 moving riders and 200-300 orders over ~2 minutes against any running instance
 * (local or live HTTPS), asserting zero double assignment, zero capacity overrun, async dispatch,
 * idempotency, webhook HMAC/replay/dedup, live SSE snapshots, and grounded AI support.
 *
 * Usage:
 *   $env:PAYMENT_WEBHOOK_SECRET = "<your-secret>"
 *   node scripts/simulate.mjs --base-url http://localhost:8080 --riders 100 --orders 240 --duration-sec 120
 */

import crypto from "node:crypto";

function parseArgs(argv) {
  const args = {
    baseUrl: "http://localhost:8080",
    riders: 100,
    restaurants: 10,
    customers: 40,
    orders: 240,
    durationSec: 120,
    riderCapacity: 3,
    sseSamples: 10,
    supportSamples: 5,
  };
  for (let i = 0; i < argv.length; i++) {
    const k = argv[i];
    const v = argv[i + 1];
    if (k === "--base-url" && v) { args.baseUrl = v.replace(/\/$/, ""); i++; }
    else if (k === "--riders" && v) { args.riders = Number(v); i++; }
    else if (k === "--restaurants" && v) { args.restaurants = Number(v); i++; }
    else if (k === "--customers" && v) { args.customers = Number(v); i++; }
    else if (k === "--orders" && v) { args.orders = Number(v); i++; }
    else if (k === "--duration-sec" && v) { args.durationSec = Number(v); i++; }
    else if (k === "--rider-capacity" && v) { args.riderCapacity = Number(v); i++; }
  }
  return args;
}

const config = parseArgs(process.argv.slice(2));
const webhookSecret = process.env.PAYMENT_WEBHOOK_SECRET;
if (!webhookSecret) {
  console.error("ERROR: PAYMENT_WEBHOOK_SECRET environment variable must be set (zero hardcoded secrets).");
  process.exit(1);
}

const CENTER = { lat: 12.9716, lng: 77.5946 };
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const rand = (min, max) => min + Math.random() * (max - min);
const percentile = (arr, p) => {
  if (arr.length === 0) return 0;
  const s = [...arr].sort((a, b) => a - b);
  return Math.round(s[Math.min(s.length - 1, Math.floor((p / 100) * s.length))]);
};

function signWebhook(rawBody, timestampSec = Math.floor(Date.now() / 1000)) {
  const mac = crypto.createHmac("sha256", webhookSecret).update(`${timestampSec}.${rawBody}`).digest("hex");
  return `t=${timestampSec},v1=${mac}`;
}

async function apiJson(path, { method = "GET", token, headers = {}, body, rawBody } = {}) {
  const h = { ...headers };
  if (token) h.Authorization = `Bearer ${token}`;
  let payload = undefined;
  if (rawBody !== undefined) {
    payload = rawBody;
    h["Content-Type"] = h["Content-Type"] || "application/json";
  } else if (body !== undefined) {
    payload = JSON.stringify(body);
    h["Content-Type"] = "application/json";
  }
  const start = performance.now();
  const res = await fetch(`${config.baseUrl}${path}`, { method, headers: h, body: payload });
  const elapsedMs = performance.now() - start;
  const text = await res.text();
  let json = null;
  try { json = text ? JSON.parse(text) : null; } catch { /* non-JSON */ }
  return { status: res.status, json, text, elapsedMs, headers: res.headers };
}

async function checkSseSnapshot(orderId, token) {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), 5000);
  try {
    const res = await fetch(`${config.baseUrl}/api/orders/${orderId}/track`, {
      headers: { Authorization: `Bearer ${token}`, Accept: "text/event-stream" },
      signal: controller.signal,
    });
    if (res.status !== 200 || !(res.headers.get("content-type") || "").includes("text/event-stream")) {
      return false;
    }
    const reader = res.body.getReader();
    const decoder = new TextDecoder();
    let buf = "";
    while (true) {
      const { value, done } = await reader.read();
      if (done) break;
      buf += decoder.decode(value, { stream: true });
      // Wait for a complete SSE frame terminated by a blank line before parsing JSON.
      const frameEnd = buf.search(/\r?\n\r?\n/);
      if (frameEnd !== -1) {
        const frame = buf.slice(0, frameEnd);
        const dataLine = frame.split(/\r?\n/).find((l) => l.startsWith("data:"));
        if (dataLine) {
          const parsed = JSON.parse(dataLine.slice(5).trim());
          controller.abort();
          return parsed.event === "snapshot" && parsed.order_id === orderId;
        }
        buf = buf.slice(frameEnd).replace(/^\r?\n\r?\n/, "");
      }
    }
    const trailingData = buf.split(/\r?\n/).find((l) => l.startsWith("data:"));
    if (trailingData) {
      const parsed = JSON.parse(trailingData.slice(5).trim());
      return parsed.event === "snapshot" && parsed.order_id === orderId;
    }
    return false;
  } catch {
    return false;
  } finally {
    clearTimeout(timer);
  }
}

async function main() {
  const startedAt = Date.now();
  console.log("Tomato Live G2 Simulator starting:", config);

  const health = await apiJson("/api/health");
  if (health.status !== 200) {
    throw new Error(`Health check failed: HTTP ${health.status} ${health.text}`);
  }

  const seed = await apiJson("/api/eval/actors", {
    method: "POST",
    body: {
      riders: config.riders,
      restaurants: config.restaurants,
      customers: config.customers,
      near: CENTER,
      rider_capacity: config.riderCapacity,
    },
  });
  if (seed.status !== 200) {
    throw new Error(`POST /api/eval/actors failed (is EVAL_HOOKS_ENABLED=true?): HTTP ${seed.status} ${seed.text}`);
  }

  const riders = seed.json.riders.map((r) => ({
    ...r,
    lat: CENTER.lat + rand(-0.025, 0.025),
    lng: CENTER.lng + rand(-0.025, 0.025),
    activeOrders: 0,
    maxSeenActive: 0,
  }));
  const restaurants = seed.json.restaurants;
  const customers = seed.json.customers;

  const stats = {
    ordersCreated: 0,
    ordersReady: 0,
    ordersAssigned: 0,
    ordersDelivered: 0,
    pingsSent: 0,
    offersAccepted: 0,
    expectedConflicts: 0,
    http429s: 0,
    sseVerified: 0,
    supportVerified: 0,
    createLatenciesMs: [],
    webhookLatenciesMs: [],
    dispatchLatenciesMs: [],
    acceptLatenciesMs: [],
    violations: [],
  };

  const orderState = new Map(); // orderId -> { readyAtMs, assignedRiderId, delivered, restaurant, customer }
  const riderById = new Map(riders.map((r) => [r.id, r]));
  let stopRiders = false;

  // Initial ping so every rider is immediately online in Redis GEO
  await Promise.all(
    riders.map(async (r) => {
      const p = await apiJson(`/api/riders/${r.id}/location`, {
        method: "POST",
        token: r.token,
        body: { lat: r.lat, lng: r.lng },
      });
      if (p.status === 200) stats.pingsSent++;
    })
  );

  // Moving-rider loop: GPS ping every ~5s, offer poll every ~1.2s
  const riderLoops = riders.map(async (rider) => {
    let lastPingAt = Date.now();
    await sleep(rand(0, 800));
    while (!stopRiders) {
      if (Date.now() - lastPingAt >= 5000) {
        rider.lat += rand(-0.0015, 0.0015);
        rider.lng += rand(-0.0015, 0.0015);
        const ping = await apiJson(`/api/riders/${rider.id}/location`, {
          method: "POST",
          token: rider.token,
          body: { lat: rider.lat, lng: rider.lng },
        });
        if (ping.status === 200) stats.pingsSent++;
        else if (ping.status === 429) stats.http429s++;
        lastPingAt = Date.now();
      }

      const offersRes = await apiJson(`/api/riders/${rider.id}/offers`, { token: rider.token });
      if (offersRes.status === 429) {
        stats.http429s++;
      } else if (offersRes.status === 200 && Array.isArray(offersRes.json?.offers)) {
        for (const offer of offersRes.json.offers) {
          const acc = await apiJson(`/api/riders/${rider.id}/offers/${offer.offer_id}/accept`, {
            method: "POST",
            token: rider.token,
          });
          if (acc.status === 429) {
            stats.http429s++;
            continue;
          }
          if (acc.status === 409) {
            stats.expectedConflicts++;
            continue;
          }
          if (acc.status !== 200) {
            stats.violations.push(`Unexpected accept HTTP ${acc.status} for order ${offer.order_id}: ${acc.text}`);
            continue;
          }

          stats.offersAccepted++;
          stats.acceptLatenciesMs.push(acc.elapsedMs);

          const st = orderState.get(offer.order_id);
          if (st) {
            if (st.assignedRiderId && st.assignedRiderId !== rider.id) {
              stats.violations.push(`DOUBLE ASSIGNMENT on order ${offer.order_id}: ${st.assignedRiderId} vs ${rider.id}`);
            } else if (!st.assignedRiderId) {
              st.assignedRiderId = rider.id;
              stats.ordersAssigned++;
              stats.dispatchLatenciesMs.push(Date.now() - st.readyAtMs);
            }
          }

          rider.activeOrders++;
          rider.maxSeenActive = Math.max(rider.maxSeenActive, rider.activeOrders);
          if (rider.activeOrders > rider.capacity) {
            stats.violations.push(`CAPACITY OVERRUN on rider ${rider.id}: ${rider.activeOrders} > ${rider.capacity}`);
          }

          // Complete delivery asynchronously after short simulated ride
          (async () => {
            try {
              await sleep(rand(150, 450));
              const picked = await apiJson(`/api/orders/${offer.order_id}/status`, {
                method: "POST",
                token: rider.token,
                body: { status: "PICKED_UP" },
              });
              if (picked.status === 200) {
                await sleep(rand(150, 450));
                const delivered = await apiJson(`/api/orders/${offer.order_id}/status`, {
                  method: "POST",
                  token: rider.token,
                  body: { status: "DELIVERED" },
                });
                if (delivered.status === 200) {
                  stats.ordersDelivered++;
                  if (st) st.delivered = true;
                }
              }
            } finally {
              rider.activeOrders = Math.max(0, rider.activeOrders - 1);
            }
          })();
        }
      }
      await sleep(1100 + rand(0, 300));
    }
  });

  // Security & idempotency spot checks before bulk run
  {
    const c = customers[0];
    const r = restaurants[0];
    const idemKey = `sim-idem-${crypto.randomUUID()}`;
    const payload = {
      restaurant_id: r.id,
      items: [{ name: "Test Dosa", quantity: 1, unit_price: 12000 }],
      delivery_location: { lat: CENTER.lat + 0.006, lng: CENTER.lng + 0.006 },
    };
    const first = await apiJson("/api/orders", { method: "POST", token: c.token, headers: { "Idempotency-Key": idemKey }, body: payload });
    const replay = await apiJson("/api/orders", { method: "POST", token: c.token, headers: { "Idempotency-Key": idemKey }, body: payload });
    const conflict = await apiJson("/api/orders", {
      method: "POST",
      token: c.token,
      headers: { "Idempotency-Key": idemKey },
      body: { ...payload, items: [{ name: "Test Dosa", quantity: 2, unit_price: 12000 }] },
    });
    if (first.status !== 201 || replay.json?.id !== first.json?.id || conflict.status !== 409) {
      stats.violations.push(`Idempotency probe failed: first=${first.status}, replay=${replay.status}, conflict=${conflict.status}`);
    }

    const badSig = await apiJson("/api/payments/webhook", {
      method: "POST",
      headers: { "X-Signature": `t=${Math.floor(Date.now() / 1000)},v1=deadbeef` },
      rawBody: JSON.stringify({ id: `bad-${crypto.randomUUID()}`, type: "payment.succeeded", data: { order_id: first.json.id, amount: 12000 } }),
    });
    if (badSig.status !== 401) {
      stats.violations.push(`Bad webhook signature returned ${badSig.status} instead of 401`);
    }

    // Duplicate webhook dedup check on this probe order
    const evtId = `evt-probe-${crypto.randomUUID()}`;
    const rawEvt = JSON.stringify({ id: evtId, type: "payment.succeeded", data: { order_id: first.json.id, amount: 12000 } });
    const wh1 = await apiJson("/api/payments/webhook", { method: "POST", headers: { "X-Signature": signWebhook(rawEvt) }, rawBody: rawEvt });
    const wh2 = await apiJson("/api/payments/webhook", { method: "POST", headers: { "X-Signature": signWebhook(rawEvt) }, rawBody: rawEvt });
    if (wh1.status !== 200 || wh2.status !== 200 || wh2.json?.duplicate !== true) {
      stats.violations.push(`Webhook dedup probe failed: wh1=${wh1.status}, wh2=${wh2.status}, dup=${wh2.json?.duplicate}`);
    }
  }

  // Launch orders smoothly across durationSec
  const intervalMs = Math.max(50, Math.floor((config.durationSec * 1000) / config.orders));
  const ssePromises = [];
  const supportPromises = [];

  for (let i = 0; i < config.orders; i++) {
    const customer = customers[i % customers.length];
    const restaurant = restaurants[i % restaurants.length];
    const createBody = {
      restaurant_id: restaurant.id,
      items: [{ name: "Masala Dosa", quantity: 1 + (i % 2), unit_price: 15000 }],
      restaurant_location: { lat: CENTER.lat + rand(-0.01, 0.01), lng: CENTER.lng + rand(-0.01, 0.01) },
      delivery_location: { lat: CENTER.lat + rand(-0.015, 0.015), lng: CENTER.lng + rand(-0.015, 0.015) },
    };

    const created = await apiJson("/api/orders", {
      method: "POST",
      token: customer.token,
      headers: { "Idempotency-Key": `sim-${i}-${crypto.randomUUID()}` },
      body: createBody,
    });
    if (created.status === 429) {
      stats.http429s++;
      continue;
    }
    if (created.status !== 201) {
      stats.violations.push(`Order create #${i} failed: HTTP ${created.status} ${created.text}`);
      continue;
    }
    stats.ordersCreated++;
    stats.createLatenciesMs.push(created.elapsedMs);
    const orderId = created.json.id;
    const total = created.json.total;

    const rawWebhook = JSON.stringify({
      id: `evt-sim-${i}-${crypto.randomUUID()}`,
      type: "payment.succeeded",
      data: { order_id: orderId, amount: total },
    });
    const wh = await apiJson("/api/payments/webhook", {
      method: "POST",
      headers: { "X-Signature": signWebhook(rawWebhook) },
      rawBody: rawWebhook,
    });
    stats.webhookLatenciesMs.push(wh.elapsedMs);
    if (wh.status !== 200) {
      stats.violations.push(`Webhook failed for ${orderId}: HTTP ${wh.status}`);
      continue;
    }

    const accepted = await apiJson(`/api/orders/${orderId}/status`, {
      method: "POST",
      token: restaurant.token,
      body: { status: "ACCEPTED" },
    });
    if (accepted.status !== 200) {
      stats.violations.push(`Order ACCEPTED failed for ${orderId}: HTTP ${accepted.status}`);
      continue;
    }

    const ready = await apiJson(`/api/orders/${orderId}/status`, {
      method: "POST",
      token: restaurant.token,
      body: { status: "READY" },
    });
    if (ready.status !== 200) {
      stats.violations.push(`Order READY failed for ${orderId}: HTTP ${ready.status}`);
      continue;
    }
    if (ready.json.assigned_rider_id !== null) {
      stats.violations.push(`INLINE ASSIGNMENT violation: order ${orderId} assigned on READY response`);
    }

    stats.ordersReady++;
    orderState.set(orderId, { readyAtMs: Date.now(), assignedRiderId: null, delivered: false, restaurant, customer });

    if (ssePromises.length < config.sseSamples && i % Math.max(1, Math.floor(config.orders / config.sseSamples)) === 0) {
      ssePromises.push(
        checkSseSnapshot(orderId, customer.token).then((ok) => {
          if (ok) stats.sseVerified++;
          else stats.violations.push(`SSE snapshot failed for order ${orderId}`);
        })
      );
    }
    if (supportPromises.length < config.supportSamples && i % Math.max(1, Math.floor(config.orders / config.supportSamples)) === 0) {
      supportPromises.push(
        apiJson("/api/support/ask", {
          method: "POST",
          token: customer.token,
          body: { order_id: orderId, question: "Where is my order?" },
        }).then((sup) => {
          if (sup.status === 200 && sup.json?.grounded === true && Array.isArray(sup.json?.tool_calls) && sup.json.tool_calls.length === 3) {
            stats.supportVerified++;
          } else {
            stats.violations.push(`Support ask failed for order ${orderId}: HTTP ${sup.status}`);
          }
        })
      );
    }

    await sleep(intervalMs);
  }

  // Grace period for final offers & deliveries to settle
  const settleDeadline = Date.now() + 20000;
  while (Date.now() < settleDeadline && stats.ordersDelivered < stats.ordersReady) {
    await sleep(500);
  }
  stopRiders = true;
  await Promise.allSettled([...riderLoops, ...ssePromises, ...supportPromises]);

  const maxRiderActive = riders.reduce((m, r) => Math.max(m, r.maxSeenActive), 0);
  const summary = {
    baseUrl: config.baseUrl,
    elapsedSeconds: Math.round((Date.now() - startedAt) / 1000),
    riders: config.riders,
    riderCapacity: config.riderCapacity,
    ordersCreated: stats.ordersCreated,
    ordersReady: stats.ordersReady,
    ordersAssigned: stats.ordersAssigned,
    ordersDelivered: stats.ordersDelivered,
    pingsSent: stats.pingsSent,
    offersAccepted: stats.offersAccepted,
    expectedConflicts: stats.expectedConflicts,
    http429s: stats.http429s,
    maxRiderActiveObserved: maxRiderActive,
    sseSnapshotsVerified: `${stats.sseVerified}/${config.sseSamples}`,
    supportChecksVerified: `${stats.supportVerified}/${config.supportSamples}`,
    createLatencyMs: { p50: percentile(stats.createLatenciesMs, 50), p95: percentile(stats.createLatenciesMs, 95), p99: percentile(stats.createLatenciesMs, 99) },
    webhookLatencyMs: { p50: percentile(stats.webhookLatenciesMs, 50), p95: percentile(stats.webhookLatenciesMs, 95) },
    dispatchLatencyMs: { p50: percentile(stats.dispatchLatenciesMs, 50), p95: percentile(stats.dispatchLatenciesMs, 95) },
    acceptLatencyMs: { p50: percentile(stats.acceptLatenciesMs, 50), p95: percentile(stats.acceptLatenciesMs, 95) },
    invariantViolations: stats.violations.length,
    violations: stats.violations.slice(0, 10),
  };

  console.log("\n=== G2 Simulation Report ===");
  console.log(JSON.stringify(summary, null, 2));

  if (stats.violations.length > 0) {
    process.exit(1);
  }
}

main().catch((err) => {
  console.error("Simulator crashed:", err);
  process.exit(1);
});
