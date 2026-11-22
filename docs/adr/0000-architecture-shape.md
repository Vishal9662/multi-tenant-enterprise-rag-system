# 0000 — Architecture shape: gateway + rag-api + ingestion-worker

- **Status:** Accepted
- **Date:** 2026-11-01
- **Deciders:** Project owner
- **Related:** [0001](0001-tenant-isolation-model.md) · [0002](0002-tenant-identity-from-token.md) · [0003](0003-tenant-context-propagation.md)

## Context

VHG Intelligence ingests tenant-owned documents asynchronously and answers questions synchronously.
The two workloads differ sharply:

| | Ingestion | Query |
|---|---|---|
| Trigger | Upload, bursty | User request, interactive |
| Duration | Seconds to minutes (parse, chunk, embed) | Hundreds of milliseconds to a few seconds |
| Failure impact | A stuck job delays one document | A stuck call delays a user |
| Scaling signal | Kafka lag, worker CPU | Request rate, p95 latency |
| Retry semantics | Bounded retries, DLQ, idempotency | Fail fast, surface the error |

The project also needs to demonstrate defensible engineering judgment, not maximal decomposition.
Fine-grained microservices are a common trap: each new service adds a network boundary, a
deployment, a failure mode, and an on-call surface, and only pays off when there is a genuine
independent driver (scaling, ownership, release cadence, isolation).

## Decision

Run **three deployables**:

1. **`rag-gateway`** — edge concerns only: authentication, tenant extraction, routing,
   request IDs, rate limiting. No business logic.
2. **`rag-api`** — the synchronous API (Maven module `rag-service`; name kept per D13): document
   upload/metadata, chat/retrieval. Internally modular: `ingestion`, `retrieval`, `chat`, `tenant`.
3. **`ingestion-worker`** — Kafka consumer that parses, chunks, embeds, and persists chunks.
   No public HTTP surface.

The API is a **modular monolith** with explicit module boundaries and no cross-module
persistence access, so a module can be extracted later without a rewrite.

## Consequences

**Positive**
- Ingestion scaling and failure isolation are independent of query latency.
- Only one boundary was added, and it has a concrete, measurable driver.
- The API stays easy to run, test, and reason about — fast feedback for a solo developer.
- Module boundaries in `rag-api` keep a future split cheap.

**Negative**
- Three deployments and two runtime hops instead of one process.
- Kafka becomes a required dependency for end-to-end tests (mitigated by Testcontainers).
- The worker and API share a database, so schema ownership must be enforced by convention
  and review, not by the network.

**New obligations**
- The `ingestion` module owns writes to `documents`/`chunks`; `retrieval` reads only.
- Events carry a versioned envelope so the worker and API can evolve independently.
- Cross-service tracing (OpenTelemetry) is required to keep the async path debuggable.

## Alternatives considered

| Alternative | Why rejected |
|---|---|
| Single monolith, no gateway | No place to centralize auth/routing; doesn't reflect the target architecture the README commits to. |
| Four+ services (separate embedding service, chunking service, LLM proxy) | No independent driver. Each would add latency and operational cost for a solo project, and an interviewer can rightly ask "what forced this split?" |
| Fully separate ingestion API service | Ingestion request volume does not yet justify a separate deployment; the upload endpoint is thin and belongs with the API until it is a measured bottleneck. |
| Database per service | Operationally expensive at this stage. Isolation is achieved with tenant-scoped rows plus PostgreSQL RLS (see ADR-0001) rather than physical separation. |

## Verification

This decision is validated when:
- A test shows query latency is unaffected while the worker is saturated or failing.
- The worker can be restarted mid-batch without duplicating chunks (idempotency test).
- `rag-api` modules do not import each other's repositories (enforced by an ArchUnit test).
