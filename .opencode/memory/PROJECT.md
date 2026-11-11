# ContextHub — Stable Project Facts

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
| Build | Maven multi-module (`com.contexthub:contexthub:0.0.1-SNAPSHOT`) |
| Security | Spring Security OAuth2 resource server (JWT) |
| JSON | Jackson 3 (`tools.jackson.*` — Boot 4 default, not `com.fasterxml.jackson`) |
| Planned storage | PostgreSQL + pgvector |
| Planned messaging | Apache Kafka |
| Planned LLM/embeddings | Provider not yet chosen |

## Modules

### `context-hub-gateway`
- Port **8080**, `spring.application.name=context-hub-gateway`, reactive stack.
- Routes `Path=/api/v1/rag/**` → `${RAG_SERVICE_URL:http://localhost:8081}` with `StripPrefix=2`.
- Main class: `com.contexthub.gateway.ContextHubGatewayApplication`.
- Actuator exposes `health,info`.

### `rag-service`
- Port **8081**, `spring.application.name=rag-service`, Spring MVC.
- Multipart limits: 25 MB per file, 30 MB per request.
- Main class: `com.contexthub.rag.RagServiceApplication`.
- **Security:** OAuth2 resource server; every request except `/actuator/health/**` and
  `/actuator/info` requires a valid JWT. Tenant comes from the `tenant_id` claim only (ADR-0002).
- **JWT trust anchor:** `contexthub.security.jwt.jwk-set-uri` (`CONTEXTHUB_JWT_JWK_SET_URI`) for
  deployed use; `contexthub.security.jwt.secret` (`CONTEXTHUB_JWT_SECRET`) for the `dev` profile.
  Neither configured → startup fails on purpose.
- Endpoints (business logic still placeholder):
  | Method | Path | Handler | Auth |
  |---|---|---|---|
  | POST | `/api/v1/chat` | `ChatController#chat` (`ChatRequest`) | required |
  | POST | `/api/v1/documents` | `IngestionController#ingest` (multipart `file`) | required |
  | DELETE | `/api/v1/documents/{documentId}` | `IngestionController#deleteDocument` | required |

## Source layout

```text
context-hub-gateway/src/main/java/com/contexthub/gateway/
rag-service/src/main/java/com/contexthub/rag/
├── config/      SecurityConfig, JwtDecoderConfig, JwtProperties
├── controller/  ChatController, IngestionController
├── dto/         ChatRequest, IngestionResponse
└── tenant/      TenantId, TenantContext, TenantContextFilter, exceptions, advice
```

Planned per-service layers: `controller`, `service`, `repository`, `dto`, `config`.

## Commands

Maven is not on the PATH on this machine; use the bundled wrapper (`mvnw.cmd`) or the Maven
distribution under `~/.m2/wrapper/dists/apache-maven-3.9.6-bin/`.

```powershell
.\mvnw.cmd clean verify                     # build + test everything
.\mvnw.cmd -pl rag-service spring-boot:run  # run RAG service (8081), dev profile for HS256
.\mvnw.cmd -pl context-hub-gateway spring-boot:run  # run gateway (8080)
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
- Package root per service: `com.contexthub.<service>`.
- No secrets in code or config — use env vars (e.g. `RAG_SERVICE_URL`).
- Tests accompany behavior changes.
- Logging is mandatory on every code change: boundaries, config choices, failures, keyed by
  tenant ID and identifiers; level by outcome (INFO/WARN/ERROR). Never log secrets, bearer
  tokens, or user content. `rag-service` logs through an MDC pattern that renders
  `[tenantId]` on every line.

## Known repo state

- `README.md` is modified vs. `HEAD` (architecture write-up expanded).
- `plan` (untracked) holds the user's own roadmap notes.
- Maven wrapper committed; `mvnw.cmd` line 43 was patched to quote the Maven path because this
  checkout lives under `C:\Users\Vishal Gohil\...` (spaces). Re-apply the patch if the wrapper is
  regenerated.
- `target/` and `.idea/` are untracked build/IDE output (ignored by `.gitignore`).
