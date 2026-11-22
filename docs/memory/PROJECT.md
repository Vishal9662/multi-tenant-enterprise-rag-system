# VHG Intelligence — Stable Project Facts

> Stable reference: modules, stack, endpoints, conventions. Change this only when facts change.
> Live status lives in `STATE.md`; history lives in `SESSION_LOG.md`.

## Purpose

Multi-tenant enterprise RAG platform: ingest organization documents securely, process them
asynchronously, and answer questions grounded in tenant-authorized content with source references.

## Stack

| Area | Choice |
|---|---|
| Language | Java 21 |
| Framework | Spring Boot 4.1.1 (parent POM) |
| Cloud | Spring Cloud 2025.1.3 |
| Gateway | Spring Cloud Gateway (WebFlux) |
| Build | Maven multi-module (`com.vhgintelligence:vhg-multi-tenant-rag-system:0.0.1-SNAPSHOT`) |
| Security | Spring Security OAuth2 resource server (JWT) |
| JSON | Jackson 3 (`tools.jackson.*` — Boot 4 default, not `com.fasterxml.jackson`) |
| Planned storage | PostgreSQL + pgvector |
| Database (local) | PostgreSQL 17 + pgvector, `pgvector/pgvector:pg17` via `../../docker-compose.yml` |
| Migrations | Flyway (`spring-boot-starter-flyway`); runs as the schema owner |
| DB integration tests | Testcontainers 2.x (`testcontainers-postgresql`, Boot-managed version) — Docker required |
| Planned messaging | Apache Kafka |
| Planned LLM/embeddings | Provider not yet chosen |

## Modules

### `rag-gateway`
- Port **8080**, `spring.application.name=rag-gateway`, reactive stack.
- Routes `Path=/api/v1/rag/**` → `${RAG_SERVICE_URL:http://localhost:8081}` with `StripPrefix=2`.
- Main class: `com.vhgintelligence.gateway.RagGatewayApplication`.
- Actuator exposes `health,info`.

### `rag-service`
- Port **8081**, `spring.application.name=rag-service`, Spring MVC.
- Multipart limits: 25 MB per file, 30 MB per request.
- **Database:** two identities by design (ADR-0001). The service connects as `vhg_app`
  (`spring.datasource.*`, no DDL, no BYPASSRLS); Flyway migrates as `vhg_owner`
  (`spring.flyway.user/password`). `config/DatabaseStartupCheck` logs the role, `row_security`
  state, and policy count at startup, and aborts if the connection fails.
- **Tenant context in SQL:** each transaction runs `SET LOCAL app.tenant_id = '<uuid>'`; policies
  compare against `nullif(current_setting('app.tenant_id', true), '')::uuid`, so a missing or
  reset setting yields zero rows (fail closed).
- Main class: `com.vhgintelligence.rag.RagServiceApplication`.
- **Security:** OAuth2 resource server; every request except `/actuator/health/**` and
  `/actuator/info` requires a valid JWT. Tenant comes from the `tenant_id` claim only (ADR-0002).
- **JWT trust anchor:** `vhg.security.jwt.jwk-set-uri` (`VHG_JWT_JWK_SET_URI`) for
  deployed use; `vhg.security.jwt.secret` (`VHG_JWT_SECRET`) for the `dev` profile.
  Neither configured → startup fails on purpose.
- Endpoints (business logic still placeholder):
  | Method | Path | Handler | Auth |
  |---|---|---|---|
  | POST | `/api/v1/chat` | `ChatController#chat` (`ChatRequest`) | required |
  | POST | `/api/v1/documents` | `IngestionController#ingest` (multipart `file`) | required |
  | DELETE | `/api/v1/documents/{documentId}` | `IngestionController#deleteDocument` | required |

## Source layout

```text
rag-gateway/src/main/java/com/vhgintelligence/gateway/
rag-service/src/main/java/com/vhgintelligence/rag/
├── config/      SecurityConfig, JwtDecoderConfig, JwtProperties, DatabaseStartupCheck
├── controller/  ChatController, IngestionController
├── dto/         ChatRequest, IngestionResponse
└── tenant/      TenantId, TenantContext, TenantContextFilter, exceptions, advice

rag-service/src/main/resources/db/migration/   Flyway migrations (V1 = documents + RLS)
docker-compose.yml, docker/postgres/init/01-roles.sh   local DB + role bootstrap
```

Planned per-service layers: `controller`, `service`, `repository`, `dto`, `config`.

## Commands

Maven is not on the PATH on this machine; use the bundled wrapper (`mvnw.cmd`) or the Maven
distribution under `~/.m2/wrapper/dists/apache-maven-3.9.6-bin/`.

```powershell
docker compose up -d                        # PostgreSQL 17 + pgvector on :5432 (roles created once)
.\mvnw.cmd clean verify                     # build + test everything (tests start their own container)
.\mvnw.cmd -pl rag-service spring-boot:run  # run RAG service (8081), dev profile for HS256 + local DB
.\mvnw.cmd -pl rag-gateway spring-boot:run  # run gateway (8080)
.\mvnw.cmd -q -pl rag-service test          # module tests
```

## Target architecture (from README)

Client → Gateway → {Ingestion Service, RAG Query Service}; ingestion publishes to Kafka,
workers parse/chunk/embed into PostgreSQL+pgvector; query path is synchronous:
embed question → tenant-scoped similarity search → LLM answer + source references.

Key invariants: server-validated tenant identity, tenant scope applied before retrieval,
idempotent consumers, bounded retries, DLQ, observability of ingestion/retrieval quality.

## Conventions

- Constructor injection; Java records for DTOs; `@ConfigurationProperties` for config.
- New tenant-owned table = `tenant_id UUID NOT NULL` as leading index column, RLS enabled **and**
  forced, one policy per command, plus a test running as the non-owner role (ADR-0001 checklist).
- Tenant GUC is always read as `nullif(current_setting('app.tenant_id', true), '')::uuid`; a bare
  `::uuid` cast breaks after `SET LOCAL` ends, when PostgreSQL resets a custom setting to `''`.
- Migrations are additive `V<n>__<description>.sql` under `../../rag-service/src/main/resources/db/migration`;
  never edit an applied migration.
- Package root per service: `com.vhgintelligence.<service>`.
- No secrets in code or config — use env vars (e.g. `RAG_SERVICE_URL`).
- Tests accompany behavior changes.
- **Tests are paused (user request, 2026-11-14):** no new or updated test cases until the user says
  otherwise. Write the code, note the coverage gap in `STATE.md`, batch the tests later.
- Logging is mandatory on every code change: boundaries, config choices, failures, keyed by
  tenant ID and identifiers; level by outcome (INFO/WARN/ERROR). Never log secrets, bearer
  tokens, or user content. `rag-service` logs through an MDC pattern that renders
  `[tenantId]` on every line.

## Known repo state

- `../../README.md` is modified vs. `HEAD` (architecture write-up expanded).
- `plan` (untracked) holds the user's own roadmap notes.
- Maven wrapper committed; `mvnw.cmd` line 43 was patched to quote the Maven path because this
  checkout lives under `C:\Users\Vishal Gohil\...` (spaces). Re-apply the patch if the wrapper is
  regenerated.
- `target/` and `../../.idea` are untracked build/IDE output (ignored by `.gitignore`).
