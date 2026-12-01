# VHG Intelligence — Current State

> Rewritten every session. This is the single source of truth for "where are we now".
> Last updated: 2026-11-29
>
> **Tests are paused by user request (2026-11-14).** No new or updated test cases until the user
> lifts it; the gap is tracked under "Known issues".

## Status

Phase 1 (tenant identity) is **done**. Phase 2 now includes tenant-scoped document upload/delete:
original files use the S3 API backed by local SeaweedFS, while metadata and lifecycle stay in
PostgreSQL and embeddings stay in `chunks`. The upload/delete path was verified by the user with
Postman on 2026-11-28. The transactional outbox and Kafka relay are implemented. The embedding
provider decision is deferred by the user; the existing local BGE-M3 implementation and 1024D
schema are provisional. The separate Kafka consumer/ingestion-worker module parses documents,
chunks text, calls the configured embedding endpoint, and writes tenant-scoped chunks before setting
`READY`. V1-V6 are applied and Flyway validated, but the outbox publisher has not successfully
delivered the existing pending event to Kafka, so end-to-end ingestion remains unverified.

- **Project identity (D12):** repo at `D:\vhg-intelligence\vhg-multi-tenant-rag-system`.
  Root `com.vhgintelligence:vhg-multi-tenant-rag-system`; modules `rag-gateway`, `rag-service`;
  packages `com.vhgintelligence.{gateway,rag}`; config prefix `vhg.security.jwt`.
- **ADR-0004 / D10:** gateway stays on Spring Cloud Gateway Server WebFlux.
- **ADR-0005 / D11:** `rag-service` runs on virtual threads (`spring.threads.virtual.enabled`).
- **D13:** module name stays `rag-service`; ADR-0000's `rag-api` is nomenclature only.
- **D20:** use Boot 4 integration starters, not bare third-party libraries. `rag-service` now starts
  on the `dev` profile (`Started RagServiceApplication`, `Database ready ... rlsPolicies=14`) after
  replacing bare `spring-kafka` with `spring-boot-starter-kafka`.

## Previously verified foundation

### Identity and edge (Phase 1)

- Gateway: only `/actuator/health/**` and `/actuator/info` are public; everything else needs a
  valid JWT (401). Route rewrites `/api/v1/rag/**` → `/api/v1/**` and strips inbound `X-Tenant-Id`.
- `rag-service` is an OAuth2 resource server; tenant comes **only** from the `tenant_id` claim
  (a client `X-Tenant-Id` is ignored — `TenantContextFilterTest`).
- `TenantId` validates UUIDs; `TenantContext` is cleared in `finally`.
- Failure mapping: no/expired/bad signature → 401; missing claim → 403; malformed claim → 400;
  missing context in app code → 500. All RFC 9457 `ProblemDetail`.
- JWT trust anchor: JWKS URI for deployed use, HS256 secret for `dev`; startup fails fast when
  neither is set.
- **Dev token:** `GET /dev/token?tenant=<uuid>[&subject=...]`, 15 min, `@Profile("dev")` only,
  own `@Order(1)` chain. `DevTokenIntegrationTest`, `DevTokenDisabledTest`.
- **Logging (D9/D14):** every layer logs at boundaries; `rag-service` renders `[tenantId]` from MDC;
  the gateway logs every exchange from a `WebFilter` at `HIGHEST_PRECEDENCE`, including the
  401/403 that Spring Security answers (route `-` when no route matched).
- **Live smoke test (2026-11-12):** through the gateway — 401 without token, 200 with token,
  spoofed `X-Tenant-Id` never reached the service, unknown path 404 pass-through.

### Persistence + RLS (Phase 2, first slice)

- `../../docker-compose.yml` + `docker/postgres/init/01-roles.sh`: `pgvector/pgvector:pg17` on `:5432`,
  `vector 0.8.7`, roles created once. Verified live: `vhg_app` has no superuser, no BYPASSRLS,
  no CREATE (DDL rejected), `row_security=on`; default privileges grant it DML on new tables.
- Two identities (ADR-0001): `spring.datasource.*` connects as `vhg_app`; Flyway migrates as
  `vhg_owner` (`spring.flyway.user/password`). `config/DatabaseStartupCheck` logs the role,
  `row_security`, and policy count at startup and aborts on failure.
- `V1__documents.sql`: `documents` (id, tenant_id, filename, content_type, size_bytes, status,
  created_at, updated_at), index `(tenant_id, created_at DESC)`, RLS **enabled and forced**,
  4 policies (select/insert/update/delete).
- `V2__chunks.sql` creates `chunks` with `embedding vector(1536)`; V6 changes it to
  `vector(1024)` for BGE-M3 dense vectors and rebuilds the HNSW cosine index. V6 fails if any
  existing non-null vectors need re-embedding first. RLS remains enabled and forced.
  The FK is **composite** `(tenant_id, document_id) → documents(tenant_id, id)`, so a chunk cannot
  point at another tenant's document even if the UUID is guessed (verified by hand: FK violation).
  V2 also adds `documents_tenant_id_key UNIQUE (tenant_id, id)`, which the composite FK needs.
- `V3__document_object_storage.sql` adds `storage_key`, `failure_reason`, lifecycle state validation,
  and tenant/status/created-time indexing for `documents`.
- SeaweedFS 4.53 runs locally in single-node `mini` mode on S3 port 8333 with a persistent Docker
  volume. `rag-service` uses AWS SDK for Java 2.x through `DocumentObjectStore`; local credentials
  and endpoint are dev-profile settings. Compose config is valid, the image is running, and the S3
  endpoint responds (unauthenticated HEAD returned 403 as expected).
- Upload stores an `UPLOADING` row under tenant RLS, writes the original using a generated key
  `tenants/{tenantId}/documents/{documentId}/original`, then marks metadata `STORED`. Failure is
  recorded as `FAILED`; cleanup is attempted if the S3 write succeeded but metadata update failed.
- Delete marks `DELETE_PENDING`, deletes the object, removes the document's chunks, and marks the
  metadata `DELETED`. Storage failures leave the document retryable in `DELETE_PENDING`.
- The API returns document ID, original filename, size, and lifecycle status.
- V4 adds a tenant-RLS protected `outbox_events` table. Upload commits the `STORED` transition and
  `DOCUMENT_STORED` event atomically. V5 adds owner-scoped claim/ack/retry functions; a scheduled
  Kafka relay is implemented. V1-V6 are applied and Flyway validated. The local Kafka broker is
  running and its KRaft quorum plus host/internal listeners are healthy. However, the active relay
  has claimed the existing pending event 9 times without publishing it; diagnose the logged
  `localhost:9092` disconnections before treating relay verification as complete.
- Local `embedding-model` Compose service uses the MIT-licensed `BAAI/bge-m3` model through
  FlagEmbedding on CPU; model weights are about 2.27 GB and are cached in a named volume. The
  service is free of hosted inference charges but uses local compute. Hosted Hugging Face inference
  is not configured.
- `ingestion-worker` is a separate Maven/Spring Boot deployable. It consumes versioned Kafka events,
  extracts text with Apache Tika, chunks with overlap, requests 1024D BGE-M3 embeddings, and atomically
  replaces tenant chunks and marks the document `READY`. Duplicate messages skip `READY` documents.
- Policies read the tenant as `nullif(current_setting('app.tenant_id', true), '')::uuid`, so a
  connection with no tenant context sees zero rows instead of all rows (fail closed).
- `persistence/DocumentTenantIsolationTest` (7 tests, runs as `vhg_app`): own rows only,
  fail-closed without context, cross-tenant INSERT rejected, cross-tenant UPDATE/DELETE affect
  zero rows, `ALTER TABLE ... DISABLE ROW LEVEL SECURITY` denied, `SET LOCAL` does not survive the
  transaction, and every table with a `tenant_id` column has RLS + force + ≥4 policies.
- `support/PostgresBackedTest` starts one shared pgvector container bootstrapped with the canonical
  `01-roles.sh`, so tests exercise the same privilege split as Compose. **Docker is required.**
- Dev run against the Compose DB: Flyway applied V1, log
  `Database ready: url=jdbc:postgresql://localhost:5432/vhg appRole=vhg_app rowSecurity=on rlsPolicies=4`,
  and `vhg_app` sees 0 documents without tenant context.

**Historical verification (2026-11-14):** 39 tests passed (10 gateway, 29 `rag-service`). Current
object-storage code compiles; tests remain paused per D16.

## Not working / not built

- No chat retrieval or LLM integration (Groq is preferred by the user); no document-level authorization.

## Next steps (in order)

1. Diagnose and fix the outbox publisher's connection failure, then verify delivery to Kafka.
2. After choosing the embedding provider, verify the full upload → Kafka → worker → `READY` path.
3. Batch the deferred tests (D16), including tenant-scoped document processing, retries, and storage failures.

## Open questions

- Groq credentials/model for the later LLM path; do not put the API key in memory or source.
- Keycloak in Compose vs. dev tokens for demos (ADR-0002 chose dev tokens).
- Groq model/credentials for the later LLM path; the user has a key but it must be supplied at runtime.

## Known issues

- **Test coverage paused (user request, 2026-11-14).** New transaction, object-storage, document
  lifecycle, and tenant-scoped repository behavior ship without tests by instruction. Batch that
  coverage before Phase 2 is called done.
- Maven is not on the PATH; use `mvnw.cmd` (line 43 patched to quote the Maven path because the
  checkout path had spaces — re-apply if the wrapper is regenerated).
- Tests that boot the context need Docker (shared PostgreSQL container in `PostgresBackedTest`).
- Outbox delivery has not succeeded against live Kafka yet; the pending event is retrying with exponential backoff. The worker/model service has not been exercised end-to-end. V6 is applied in the current local DB; it aborts if non-null 1536D embeddings exist in a fresh database.
- The active `rag-service` reports health UP but logs repeated `Bootstrap broker localhost:9092 disconnected` warnings. Kafka's quorum and listeners currently probe healthy; inspect the active service's producer exception to resolve this mismatch.

- `TenantContext` is a `ThreadLocal`: any `@Async`/executor path must copy it, and the DB tenant
  GUC is per transaction (`SET LOCAL`), so both must be established on the same thread/connection
  (ADR-0003). No `TaskDecorator` exists yet.
- `mvnw.cmd` reports BUILD FAILURE (exit -1) when a `spring-boot:run` JVM is killed — expected.

