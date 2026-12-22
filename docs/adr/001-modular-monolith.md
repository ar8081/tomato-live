# ADR 001: Modular Monolith with Spring Boot 3.4 & Java 21

## Context
Tomato Live is built solo over 5 days for India AI Open Round 2, where 50% of the score is a 20-minute AI walkthrough of code clarity and correctness. Target load is 50,000 orders/day (~0.6 orders/sec average, bursty peaks).

## Decision
Build a **single Spring Boot 3.4 (Java 21, Maven) modular monolith** with eight strictly separated packages (`common`, `identity`, `order`, `payment`, `location`, `dispatch`, `tracking`, `support`). Enforce one-way dependencies and communicate via narrow interfaces/records (no cross-module JPA entity references).

## Consequences
- **Positive:** Fast local dev, single Docker deploy, atomic DB transactions across order/offer/rider rows, easy to explain every line in a 20-minute walkthrough.
- **Negative:** All modules scale together initially (acceptable at 50k/day; dispatch worker & SSE gateway can be extracted later without rewriting domain logic).

## Alternatives Rejected
- **Microservices:** Distributed transactions/saga complexity adds failure modes and slows solo delivery with no benefit at 50k orders/day.
