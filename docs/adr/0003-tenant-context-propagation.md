# 0003 — Tenant context propagation and failure semantics

- **Status:** Accepted
- **Date:** 2026-11-01
- **Related:** [0001](0001-tenant-isolation-model.md) · [0002](0002-tenant-identity-from-token.md)

## Context

Once the token is validated, the tenant must reach the code that queries the database —
synchronously (request threads), asynchronously (Kafka consumers, executors), and in logs
and traces. Carrying it implicitly invites hidden coupling; carrying it in every DTO invites
spoofing and noise.

## Decision

1. **`TenantId` is a value object** (record wrapping `UUID`) that validates on construction.
   A `String` tenant never travels past the boundary.
2. **`TenantContext`** is a `ThreadLocal` populated by a filter *inside* the Spring Security
   filter chain (after authentication), and cleared in a `finally` block. It is plumbing,
   not an API: business code receives `TenantId` as an explicit parameter.
3. **`tenantId` is put in the MDC** for the request duration, so every log line is attributable.
4. **Async propagation** is explicit: a `TaskDecorator` copies the context to executor threads,
   and Kafka events carry `tenantId` in a versioned envelope. Async code re-establishes context
   from the event, never from a shared static.
5. **Failure semantics — fail closed, never default:**

| Situation | Response |
|---|---|
| No token, expired token, bad signature | `401 Unauthorized` |
| Valid token without a `tenant_id` claim | `403 Forbidden` |
| Malformed `tenant_id` (not a UUID) | `400 Bad Request` |
| Token tenant ≠ tenant of the addressed resource | `403 Forbidden` |
| No tenant in context when a query needs one | `500` + alert (a programming error, never a fallback tenant) |

6. Errors use RFC 9457 `ProblemDetail` with a stable `type` and no tenant-identifying detail
   in the body.

## Consequences

**Positive**
- Tenant scope is visible in method signatures, so tests and reviews catch omissions.
- Logs and traces are searchable per tenant without extra plumbing.
- The failure matrix is explicit, so the gateway and services return consistent codes.

**Negative**
- `ThreadLocal` is fragile with reactive or manually created threads; mitigated by the
  `TaskDecorator` rule and by never using it in the reactive gateway.
- Explicit parameters add ceremony to every service method — accepted as the price of
  testability.

**New obligations**
- Every new entry point (HTTP, Kafka, scheduler) must establish or reject tenant context.
- Context cleanup needs a test that proves no leakage between requests on a pooled thread.

## Alternatives considered

| Alternative | Why rejected |
|---|---|
| `ThreadLocal` only, read anywhere | Hidden dependency, untestable, and silently wrong on async paths. |
| Tenant in every request DTO | Spoofable, duplicates data, and lets a body disagree with the token. |
| Tenant in a static/global | Shared mutable state across tenants — the exact bug this design prevents. |
| Derive tenant at query time from the JWT again | Requires token plumbing into the persistence layer; context established once at the edge of the service is clearer. |
