# VHG Intelligence — Current State

> Rewritten every session. This is the single source of truth for "where are we now".
> Last updated: 2026-11-14
>
> **Tests are paused by user request (2026-11-14).** No new or updated test cases until the user
> lifts it; the gap is tracked under "Known issues".

## Status

Phase 1 (tenant identity) is **done**. Phase 2 (persistence + tenant RLS) has landed its first
slice: `documents` exists with policies enforced by the real privilege split, and the local
Compose database is verified. No repository/service code uses the table yet.

- **Project identity (D12):** repo at `D:\vhg-intelligence\vhg-multi-tenant-rag-system`.
  Root `com.vhgintelligence:vhg-multi-tenant-rag-system`; modules `rag-gateway`, `rag-service`;
  packages `com.vhgintelligence.{gateway,rag}`; config prefix `vhg.security.jwt`.
- **ADR-0004 / D10:** gateway stays on Spring Cloud Gateway Server WebFlux.
- **ADR-0005 / D11:** `rag-service` runs on virtual threads (`spring.threads.virtual.enabled`).
- **D13:** module name stays `rag-service`; ADR-0000's `rag-api` is nomenclature only.

## Working (verified by tests)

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
- `V2__chunks.sql`: `chunks` (id, tenant_id, document_id, chunk_index, content, token_count,
  `embedding vector(1536)`, created_at), HNSW cosine index, RLS enabled and forced, 4 policies.
  The FK is **composite** `(tenant_id, document_id) → documents(tenant_id, id)`, so a chunk cannot
  point at another tenant's document even if the UUID is guessed (verified by hand: FK violation).
  V2 also adds `documents_tenant_id_key UNIQUE (tenant_id, id)`, which the composite FK needs.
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

**39 tests pass** (10 gateway, 29 `rag-service`); `.\mvnw.cmd clean verify` is green.

## Not working / not built

- No `service`/`repository` layer; nothing reads or writes `documents` or `chunks` yet.
- **No request-scoped `SET LOCAL app.tenant_id` plumbing** — only tests set the GUC, so the app
  would currently see zero rows even with a valid token.
- No chunking/embedding code, no Kafka, no LLM.

## Next steps (in order)

1. Tenant-aware transaction plumbing: set `app.tenant_id` from `TenantContext` on every connection
   a request uses (`SET LOCAL` inside a transaction), plus a `TransactionTemplate`/JDBC helper so
   callers cannot forget it. This is the blocker for any real query.
2. `repository`/`service` slice for `documents` so `IngestionController` stops returning placeholders.
3. Batch the deferred tests (D16) — including extending the isolation meta-test over `chunks`.

## Open questions

- LLM/embedding provider (Phase 3/4 config). `chunks.embedding` is fixed at 1536 by choice; a
  different model needs a new migration + re-embed.
- Keycloak in Compose vs. dev tokens for demos (ADR-0002 chose dev tokens).
- Chunking/embedding: worker module now, or a Kafka consumer inside `rag-service` first?

## Known issues

- **Test coverage paused (user request, 2026-11-14).** The 39 existing tests still pass, but new
  work (starting with `chunks`) ships uncovered by design. Batch them before Phase 2 is called done.
- Maven is not on the PATH; use `mvnw.cmd` (line 43 patched to quote the Maven path because the
  checkout path had spaces — re-apply if the wrapper is regenerated).
- Tests that boot the context need Docker (shared container in `PostgresBackedTest`).
- `TenantContext` is a `ThreadLocal`: any `@Async`/executor path must copy it, and the DB tenant
  GUC is per transaction (`SET LOCAL`), so both must be established on the same thread/connection
  (ADR-0003). No `TaskDecorator` exists yet.
- `mvnw.cmd` reports BUILD FAILURE (exit -1) when a `spring-boot:run` JVM is killed — expected.
