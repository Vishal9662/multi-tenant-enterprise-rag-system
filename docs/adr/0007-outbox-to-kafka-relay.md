# 0007 - Tenant-safe transactional outbox relay

- **Status:** Accepted
- **Date:** 2026-11-28
- **Deciders:** Project owner
- **Related:** [0001](0001-tenant-isolation-model.md) · [0003](0003-tenant-context-propagation.md) · [0006](0006-document-object-storage.md)

## Context

Document metadata and original files live in different systems. After a document reaches
`STORED`, the API must hand an ingestion event to Kafka without losing it if the process stops
after the database commit. RLS also prevents the application role from scanning other tenants'
outbox rows.

## Decision

1. Write `DOCUMENT_STORED` to a tenant-RLS protected PostgreSQL outbox in the same transaction as
   the document's `STORED` transition.
2. A scheduled relay claims pending events through narrow `SECURITY DEFINER` functions, publishes
   a versioned JSON envelope to Kafka, then marks each event published.
3. Failed sends use bounded exponential delay. A crash after Kafka accepts a message but before
   PostgreSQL records the acknowledgement can produce a duplicate; consumers must be idempotent.
4. Keep direct outbox access tenant-scoped. The claim functions expose only metadata needed by the
   internal relay, and execution is limited to `vhg_app`.

## Consequences

**Positive**
- A successful upload cannot silently lose its ingestion handoff after database commit.
- Kafka outages leave retryable records in PostgreSQL.
- RLS stays enabled and forced for normal application table access.

**Negative**
- At-least-once delivery requires idempotent consumers.
- The database functions are part of the security boundary and need runtime verification.
- Local Kafka is a single-node development broker, not a production topology.

## Alternatives considered

| Alternative | Why rejected |
|---|---|
| Publish inside the HTTP request after commit | A process crash between commit and send loses the event. |
| Poll the table as `vhg_app` | RLS correctly hides other tenants' rows. |
| Connect the relay as the table owner | Gives the relay process broader database access than needed. |

## Verification

- Apply V4/V5 on Compose and verify claim, acknowledge, and retry as `vhg_app`.
- Deferred tests should verify concurrent claims and idempotent worker replay when D16 is lifted.
