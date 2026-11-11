# ContextHub — Current State

> Rewritten every session. This is the single source of truth for "where are we now".
> Last updated: 2026-11-11

## Status

Phase 1 (tenant identity) is **nearly done**: both the gateway and `rag-service` validate JWTs,
and the API derives tenant context from the claim. Missing: a way to mint tokens for manual
testing, and the module rename.

- **ADR-0004 (2026-11-11):** the gateway stays on Spring Cloud Gateway Server WebFlux; no Web MVC
  migration. Recorded in `docs/adr/0004-gateway-runtime.md` and decision D10. No code change needed.
- **ADR-0005 (2026-11-11):** `rag-service` serves requests on virtual threads
  (`spring.threads.virtual.enabled: true`). Recorded in `docs/adr/0005-virtual-threads-rag-service.md`
  and decision D11. Verified by `VirtualThreadIntegrationTest` (real Tomcat, asserts a virtual thread).

## Working (verified by tests)

- Gateway: reactive security, only `/actuator/health/**` and `/actuator/info` are public;
  everything else requires a valid JWT (401). Route rewrites `/api/v1/rag/**` → `/api/v1/**`
  and strips inbound `X-Tenant-Id`. 4 tests green.
- `rag-service` is an OAuth2 resource server: everything except `/actuator/health/**` and
  `/actuator/info` requires a valid JWT (401 otherwise).
- Tenant is read **only** from the `tenant_id` JWT claim; a client-supplied `X-Tenant-Id`
  header is ignored (`TenantContextFilterTest`).
- `TenantId` value object validates UUIDs; `TenantContext` is cleared in `finally`
  (no leakage across pooled threads).
- Failure mapping: no/expired/bad-signature token → 401; missing claim → 403;
  malformed claim → 400; missing context in app code → 500. All as RFC 9457 `ProblemDetail`.
- JWT trust anchor: JWKS URI for deployed use, HS256 secret for the `dev` profile; startup
  fails fast when neither is set.
- 18 tests pass; full reactor `.\mvnw.cmd clean verify` is green (both modules build).

- **Dev token endpoint:** `GET /dev/token?tenant=<uuid>[&subject=...]` mints a 15-minute HS256
  token. `@Profile("dev")` only, served by its own `@Order(1)` security chain; absent otherwise.
  Tests: `DevTokenIntegrationTest` (mint → call API → 200), `DevTokenDisabledTest`.
- **Logging (D9):** every layer logs at its boundaries. `rag-service` renders `[tenantId]` on
  every line from MDC; the gateway logs one line per proxied request with route, status, and
  duration (`web/RequestLoggingFilter`). Secrets, tokens, and message/document content are never
  logged — only IDs, sizes, and counts.
- **Gateway tests are hermetic:** the forwarding test now starts a stub `HttpServer` (wired via
  `${RAG_SERVICE_URL}`) instead of calling `:8081`, and asserts the rewritten path
  (`/api/v1/chat`), the forwarded `Authorization` header, and that a client `X-Tenant-Id` is
  dropped. The old version depended on whether a developer had the API running.
- 26 tests pass in total: 21 in `rag-service`, 5 in the gateway.

## Not working / not built

- `rag-service` module name does not match ADR-0000 (`rag-api`).
- No `service`/`repository` layer, no persistence, no Kafka, no LLM, no Docker Compose.

## Next steps (in order)

1. **Live smoke test** — start both services with `dev`, mint a token, call through the gateway
   (`/api/v1/rag/chat`). This is the only unverified piece: the route rewrite has no live
   downstream in tests.
2. **Rename `rag-service` → `rag-api`** (module dir, artifactId; package stays `com.contexthub.rag`).
3. Then Phase 2 (persistence + RLS) per ADR-0001.

## Open questions

- Embedding model and LLM provider (affects Phase 3/4 config).
- Keycloak in Compose vs. dev token endpoint for demos — ADR-0002 chose dev tokens for now;
  revisit when the demo story needs a real IdP.
- Chunking/embedding: separate worker module now, or a Kafka consumer inside `rag-service` first?

## Known issues

- Maven is not on the PATH; the repo has a wrapper being added (`.mvn/wrapper`, `mvnw.cmd`).
- `TenantContext` is a `ThreadLocal`: any future `@Async`/executor path must copy it explicitly
  (ADR-0003). No `TaskDecorator` exists yet.
