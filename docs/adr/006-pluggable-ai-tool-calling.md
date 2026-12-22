# ADR 006: Pluggable Tool-Calling AI Support with Grounded Fallback

## Context
`POST /api/support/ask` must answer *"where is my order?"* and *"why is it late?"* with zero hallucinated statuses and classify delay reasons for ops, even if an external LLM key is unset or temporarily unavailable.

## Decision
- Define a small `LlmClient` interface exposing read-only grounded tools: `get_order_status`, `get_order_timeline`, and `get_delay_analysis`.
- Enforce caller authorization (`order_id` ownership/role check) **before** executing any tool.
- Classify delay reasons deterministically from DB/Redis evidence (`NONE`, `PAYMENT_PENDING`, `RESTAURANT_PREP_DELAY`, `NO_RIDER_AVAILABLE`, `DISPATCH_TIMEOUT_RETRY`, `RIDER_OFFLINE`, `TRAFFIC_OR_DISTANCE`).
- Wire an external LLM provider via `LLM_PROVIDER` / `LLM_API_KEY`; when `LLM_PROVIDER=none` (or on provider timeout), run a clean deterministic fallback executor that formats the answer strictly from tool outputs and returns `tool_calls` + `delay_reason`.

## Consequences
- **Positive:** Zero hallucinated order statuses; reliable CI/eval execution without hard-coding paid API keys; trivial provider switching (Gemini/OpenAI/Anthropic).
- **Negative:** Deterministic fallback responses are structured/concise rather than conversational when no LLM key is configured.

## Alternatives Rejected
- **Free-form prompt stuffing without tool execution:** Harder to audit, risks stale or fabricated statuses.
