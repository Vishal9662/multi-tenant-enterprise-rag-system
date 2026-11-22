# VHG Intelligence — Session Log

> Append-only history. **Newest entry at the top.** One entry per work session.
> Use the template at the bottom. Keep it short: what changed, what broke, what's next.

---

## 2026-11-14 — Phase 2 first slice: Postgres + pgvector, `documents` with RLS

**Goal:** Get real persistence under the tenant model, enforced by the database rather than by
remembering a `where` clause.

**Done**
- Local DB verified live (`docker compose up -d`): `pgvector/pgvector:pg17`, `vector 0.8.7`,
  `vhg_owner` superuser, `vhg_app` with no BYPASSRLS and no `CREATE` on `public` (a DDL attempt
  fails with *permission denied for schema public*), default privileges in place.
- `../../rag-service/pom.xml`: `spring-boot-starter-jdbc`, `postgresql`, `spring-boot-starter-flyway`,
  `flyway-database-postgresql`, `spring-boot-testcontainers`, `testcontainers-postgresql`,
  `testcontainers-junit-jupiter`.
- Config: `spring.datasource.*` = app role, `spring.flyway.user/password` = owner, empty defaults
  in `application.yml`, local values in `application-dev.yml`.
- `config/DatabaseStartupCheck` — logs `appRole`, `row_security`, policy count at startup, aborts
  when the datasource is unusable.
- `V1__documents.sql` — `documents` table, `(tenant_id, created_at)` index, RLS enabled **and
  forced**, select/insert/update/delete policies.
- `support/PostgresBackedTest` — one shared container bootstrapped with the canonical
  `../../docker/postgres/init/01-roles.sh`; existing 4 integration tests now extend it.
- `persistence/DocumentTenantIsolationTest` — 7 tests, all as `vhg_app`.

**Decisions:** D15 (two DB identities + `nullif` fail-closed tenant GUC + Docker-required tests).

**Verified**
- `.\mvnw.cmd clean verify` → BUILD SUCCESS, **39 tests** (10 gateway, 29 `rag-service`).
- Dev run against Compose: Flyway applied V1, `Database ready: appRole=vhg_app rowSecurity=on
  rlsPolicies=4`, and `vhg_app` sees 0 rows with no tenant context.

**Not done / next**
- `V2__chunks.sql` with `embedding vector(1536)`; then request-scoped `SET LOCAL app.tenant_id`.

**Notes for next session**
- Boot 4 splits autoconfiguration per integration: `flyway-core` alone does **nothing** — use
  `spring-boot-starter-flyway` *plus* `org.flywaydb:flyway-database-postgresql` (without the
  latter: *Unsupported Database: PostgreSQL 17.12*).
- Testcontainers 2.0.5 renamed the artifacts (`testcontainers-postgresql`) and
  `org.testcontainers.postgresql.PostgreSQLContainer` is **not** generic — `new
  PostgreSQLContainer("pgvector/pgvector:pg17")`, no `<>`.
- The RLS gotcha that cost a cycle: after a `SET LOCAL` transaction ends, a custom GUC reverts to
  `''`, not NULL, so a bare `::uuid` cast fails with *invalid input syntax for type uuid: ""*.
  Always `nullif(current_setting('app.tenant_id', true), '')::uuid`.
- `SET LOCAL` needs `connection.setAutoCommit(false)`; the isolation test commits per statement and
  uses a unique tenant UUID per test, so there is no cleanup code to maintain.

---

## 2026-11-13 — Edge logging fix: rejected requests now appear in the gateway log

**Goal:** Close the gap found by the smoke test — 401/403 produced no line at the edge.

**Cause:** `RequestLoggingFilter` was a Spring Cloud Gateway `GlobalFilter`, so it only ran after a
route matched; Spring Security answers 401/403 before the gateway chain, leaving those requests
invisible. Its javadoc even documented the limitation.

**Done**
- `web/RequestLoggingFilter` now implements `WebFilter` (still `Ordered.HIGHEST_PRECEDENCE`). Spring
  Security's `WebFilterChainProxy` runs at -100, so this wraps security and sees every exchange.
  Route id is read at completion time, so accepted requests still log `route=rag-api`; rejects log
  `route=-`. Actuator successes dropped to DEBUG to keep probe noise out of INFO.
- Tests: `RequestLoggingFilterTest` (401→WARN, 200→INFO with route, actuator→DEBUG, chain error→ERROR)
  and `GatewaySecurityIntegrationTest.logsRejectedRequestsAtTheEdge` (real 401 through the edge).
- `REQUEST_LOG` format unchanged, so existing greps/alerting still work.

**Verified:** `.\mvnw.cmd clean verify` → BUILD SUCCESS, **32 tests** (10 gateway, 22 `rag-service`).

**Not done / next**
- Phase 2: Postgres + pgvector, `documents`/`chunks` with `tenant_id` + RLS (ADR-0001).

**Notes for next session**
- Do not convert this filter back to a `GlobalFilter`: it would silently stop logging rejections.
- 403 is covered by the same code path but the current security config never denies after
  authentication (there are no roles yet), so only 401 has an integration test.

---

## 2026-11-12 — Live smoke test through the gateway (passed)

**Goal:** Verify the end-to-end path that tests could not cover: real gateway → real API.

**Done**
- Ran both services on the `dev` profile (`.\mvnw.cmd -pl <module> spring-boot:run "-Dspring-boot.run.profiles=dev"`),
  health UP on :8081 and :8080.
- Minted a token (`GET :8081/dev/token?tenant=<uuid>`) and exercised the edge:
  no token → **401**; valid token + spoofed `X-Tenant-Id` → **200**, body
  `RAG chat controller placeholder: …`; unknown path under `/api/v1/rag/` → **404** pass-through;
  `/actuator/health` public.
- Logs confirm the rewrite (`/api/v1/rag/chat` → `/api/v1/chat`), the tenant taken from the
  `tenant_id` claim (spoofed header value absent), `[tenantId]` MDC on every API line, and one
  gateway line per proxied request (`route=rag-api -> 200 in 10 ms`).
- Also confirmed the name decision (D13) and documented it in `../adr/0000-architecture-shape.md`.

**Not done / next**
- Phase 2: Postgres + pgvector, `documents`/`chunks` with `tenant_id` and RLS (ADR-0001).
- Optional follow-up: the gateway logs nothing for requests rejected by security (401/403 happen
  before `RequestLoggingFilter`), so unauthenticated probes are invisible.

**Notes for next session**
- Two false alarms during the run were shell artifacts, not bugs: PowerShell strips inner double
  quotes when passing `-d '{"message":"…"}'` to `curl.exe` (→ API returned 400 JSON parse error),
  and reusing `$token` in a fresh PowerShell process sent an empty bearer token (→ 401). Send the
  body with `--data-binary "@file"` and always assign `$token = $tok.token` in the same script.
- Kill the runs by port (`Get-NetTCPConnection -LocalPort 8080/8081`); the wrapper then reports
  BUILD FAILURE with exit code -1, which is expected when the JVM is stopped.

---

## 2026-11-01 — Dev tokens, mandatory logging, hermetic gateway tests

**Goal:** Make the slice demoable by hand, and make the system observable enough to debug.

**Done**
- Dev token endpoint: `com.vhgintelligence.rag.dev` (`DevTokenController`, `DevTokenConfig`,
  `DevSecurityConfig`) — `GET /dev/token?tenant=<uuid>&subject=...`, 15-minute HS256 token,
  `@Profile("dev")` only, own `@Order(1)` chain. Tests: `DevTokenIntegrationTest`,
  `DevTokenDisabledTest`.
- Postman collection + environment under `../postman` covering mint → gateway → direct →
  spoofed header → 401 cases.
- Logging added to `TenantContextFilter`, `TenantExceptionHandler`, `ChatController`,
  `IngestionController`, `DevTokenController`, both `JwtDecoderConfig`s, `SecurityConfig`,
  `GatewaySecurityConfig`; new gateway `web/RequestLoggingFilter` (route, status, duration).
- `rag-service/application.yml` console pattern renders `[%X{tenantId:--}]` on every line.
- Convention recorded: `../../AGENTS.md`, ``, `DECISIONS.md` **D9**.

**Decisions:** D9 — logging is part of every code change (levels by outcome; never log secrets,
tokens, or tenant content).

**Verified:** `.\mvnw.cmd clean verify` → BUILD SUCCESS, **26 tests** (21 `rag-service`,
5 gateway).

**Not done / next**
- Live smoke test through the gateway (`:8080/api/v1/rag/chat`) — still unverified end to end.
- Rename `rag-service` → `rag-api` (ADR-0000).

**Notes for next session**
- The gateway forwarding test used to call the real `:8081` and asserted "2xx or 5xx", so it
  passed or failed depending on whether the API happened to be running. It now starts a stub
  `HttpServer` and is wired through `${RAG_SERVICE_URL}` — do **not** replace that with
  `@DynamicPropertySource` on `routes[0].uri`, which breaks route binding validation.
- Gateway is reactive: it needs `ReactiveJwtDecoder`; the API uses the servlet `JwtDecoder`.
- `WebTestClient` is not auto-configured in this Boot 4 setup; build it with
  `WebTestClient.bindToServer().baseUrl(...)`.

---

## 2026-11-01 — Phase 1 start: ADRs 0000–0003 and tenant enforcement in `rag-service`

**Goal:** Close the Phase 1 design and land the first working slice of tenant identity.

**Done**
- `docs/adr/0000..0003` + `../adr/README.md` index — architecture shape, isolation model
  (pool + RLS), tenant from validated token, context propagation/failure matrix.
- **Gateway routing bug fixed:** the route used `StripPrefix=2`, which turned
  `/api/v1/rag/chat` into `/rag/chat` — a path the API does not serve. Replaced with
  `RewritePath=/api/v1/rag/(?<segment>.*), /api/v1/$\{segment}`, and added
  `RemoveRequestHeader=X-Tenant-Id` to the route.
- `../../rag-service/pom.xml`: `spring-boot-starter-security-oauth2-resource-server` plus
  `spring-boot-starter-test` and `spring-boot-starter-webmvc-test`.
- New `com.vhgintelligence.rag.tenant`: `TenantId`, `TenantContext`, `TenantContextFilter`,
  `MissingTenantClaimException`, `InvalidTenantIdException`, `MissingTenantContextException`,
  `TenantExceptionHandler`.
- New `com.vhgintelligence.rag.config`: `SecurityConfig`, `JwtDecoderConfig`, `JwtProperties`.
- `application.yml` / `application-dev.yml`: JWKS-or-secret trust anchor, fail-fast when unset.
- New `com.vhgintelligence.gateway.config`: `GatewaySecurityConfig` (reactive, `ReactiveJwtDecoder`),
  `JwtDecoderConfig`, `JwtProperties`; gateway `application.yml` / `application-dev.yml`.
- Gateway tests: `GatewaySecurityIntegrationTest` (4 tests) — health public, 401 without token,
  401 expired, valid token forwarded. **22 tests total across both modules.**
- Tests: `TenantIdTest`, `TenantContextTest`, `TenantContextFilterTest`,
  `TenantAccessIntegrationTest` — **18 tests, all green**.

**Decisions:** ADR-0000 (3 deployables), ADR-0001 (pool + RLS), ADR-0002 (token-only tenant),
ADR-0003 (context + failure matrix). Back-filled as D8–D11 in `DECISIONS.md`? **No** — ADRs are
the record now; `DECISIONS.md` only keeps D8 pointing at `docs/adr/`.

**Verified:** `mvn -pl rag-service test` → 18/18 pass. Compilation fixed twice: Boot 4 uses
Jackson 3 (`tools.jackson.*`) and the renamed starter `spring-boot-starter-security-oauth2-resource-server`.

**Not done / next**
- Gateway security (unauthenticated edge today).
- Dev token endpoint so the flow can be demoed with `curl`.
- Rename `rag-service` → `rag-api` (ADR-0000).

**Notes for next session**
- Maven is not on PATH. Use `~/.m2/wrapper/dists/apache-maven-3.9.6-bin/.../bin/mvn.cmd`, or
  `mvnw.cmd` once the wrapper generation finishes (it was in progress).
- `TenantContextFilter` deliberately writes 4xx responses itself: filter exceptions never reach
  `@RestControllerAdvice`.
- The filter runs inside the security chain via `addFilterAfter(..., AuthorizationFilter.class)`
  and its auto-registration is disabled to avoid double execution.

---

## 2026-11-01 — Memory system bootstrap

**Goal:** Give the project continuity across stateless chat sessions.

**Done**
- Created `` with `PROJECT.md`, `STATE.md`, `DECISIONS.md`, `SESSION_LOG.md`.
- Created `../../AGENTS.md` with a read-at-start / update-at-end memory protocol.
- Created `../../opencode.json` with `instructions` so PROJECT/STATE/DECISIONS auto-load each session.
- Added `/save-context` and `/recall` commands.
- Added `../../.gitignore` for `target/`, `.idea/`, IDE and OS files.
- Recorded the existing scaffold state (modules, ports, routes, placeholder endpoints) in `PROJECT.md`.

**Decisions:** D6 (memory in repo). D1–D5 back-filled from the existing code and `plan`.

**Verified:** `instructions` auto-load confirmed — memory files were injected into the session after creation.

**Not done / next**
- Memory files are not committed yet; commit them with the scaffold.
- Follow the "Next steps" list in `STATE.md`, starting with the tenant model.

**Notes for next session**
- `../../README.md` is modified but uncommitted; `plan` is untracked and belongs to the user.
- No business logic exists yet — controllers are placeholders.

---

<!--
## YYYY-MM-DD — <short title>

**Goal:** <what we set out to do>

**Done**
- <concrete change, with file paths>

**Decisions:** <D-numbers added to DECISIONS.md, or "none">

**Verified:** <build/test/run evidence, or "not verified">

**Not done / next**
- <the single most useful next action>

**Notes for next session**
- <traps, WIP branches, uncommitted files, open questions>
-->
