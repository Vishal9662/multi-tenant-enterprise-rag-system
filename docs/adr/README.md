# Architecture Decision Records

Every significant technical decision in VHG Intelligence is recorded here as a short, immutable
document: the context, the decision, the consequences, and the alternatives we rejected.

The goal is that a reader — or an interviewer — can see *why* the system looks the way it does,
not just what it does. Decisions are never deleted; they are superseded by a later ADR.

## Format

| Field | Meaning |
|---|---|
| Status | `Proposed` · `Accepted` · `Superseded by NNNN` · `Deprecated` |
| Context | The forces at play: requirements, constraints, scale, cost |
| Decision | What we will do, stated in one sentence |
| Consequences | What becomes easier, harder, or newly required |
| Alternatives | What we rejected and the specific reason |

## Index

| ADR | Title | Status |
|---|---|---|
| [0000](0000-architecture-shape.md) | Architecture shape: gateway + rag-api + ingestion-worker | Accepted |
| [0001](0001-tenant-isolation-model.md) | Tenant isolation model: pool + PostgreSQL RLS | Accepted |
| [0002](0002-tenant-identity-from-token.md) | Tenant identity from a validated token, not headers | Accepted |
| [0003](0003-tenant-context-propagation.md) | Tenant context propagation and failure semantics | Accepted |
| [0004](0004-gateway-runtime.md) | Gateway runtime: Server WebFlux over Server Web MVC | Accepted |
| [0005](0005-virtual-threads-rag-service.md) | Virtual threads for `rag-service` request processing | Accepted |
| [0006](0006-document-object-storage.md) | Original document storage: S3 API with SeaweedFS for local development | Accepted |
| [0007](0007-outbox-to-kafka-relay.md) | Tenant-safe transactional outbox relay | Accepted |
| [0008](0008-local-bge-m3-embeddings.md) | Local BGE-M3 dense embeddings | Accepted |
