# 0006 - Original document storage: S3 API with SeaweedFS for local development

- **Status:** Accepted
- **Date:** 2026-11-22
- **Deciders:** Project owner
- **Related:** [0000](0000-architecture-shape.md) · [0001](0001-tenant-isolation-model.md)

## Context

Original files must remain available for reprocessing when parsing, chunking, or embedding changes.
Storing multi-megabyte document binaries in PostgreSQL would couple database growth and backups to
the raw-file workload. Local development also needs an S3-compatible service that can be replaced
without changing ingestion business logic.

## Decision

1. Store original document bytes in a private S3-compatible object store. Use SeaweedFS's
   single-node `weed mini` mode in local Docker Compose; production deployments must configure a
   durable, backed-up deployment appropriate to their availability requirements.
2. Access storage through the AWS SDK for Java 2.x S3 client behind the `DocumentObjectStore`
   interface. Endpoint, region, bucket, and credentials are configuration, not business logic.
3. Keep document metadata and lifecycle in PostgreSQL `documents`, protected by tenant RLS.
   Store embeddings and text chunks in the existing `chunks` table.
4. Generate object keys from the trusted tenant UUID and document UUID. Never use a client
   filename as an object key or grant clients direct bucket access.
5. Model upload and deletion progress in document status because S3 operations and PostgreSQL
   transactions cannot commit atomically. Failed cross-system operations require compensation or
   retry.

## Consequences

**Positive**
- Original documents can be reprocessed without asking tenants to upload them again.
- Raw-file storage is independent of relational metadata and vector-search growth.
- The S3 client boundary supports switching between local SeaweedFS and a hosted S3-compatible
  provider through configuration.
- Tenant-scoped metadata remains the authorization source; generated object keys are opaque storage
  references, not authorization tokens.

**Negative**
- PostgreSQL and object storage need lifecycle reconciliation because there is no shared
  transaction.
- A single-node local SeaweedFS container is for development, not a production durability design.
- S3-compatible implementations differ in feature support; required operations must be validated
  against each selected backend.


## Verification

- A local upload persists the original object and tenant-scoped metadata with matching IDs and
  storage key.
- A tenant cannot retrieve or delete another tenant's document through the API.
- Upload and delete failures leave a retryable lifecycle state and do not claim completion.
