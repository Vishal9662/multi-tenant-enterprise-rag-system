# ContextHub — Session Log

> Append-only history. **Newest entry at the top.** One entry per work session.
> Use the template at the bottom. Keep it short: what changed, what broke, what's next.

---

## 2026-11-01 — Dev tokens, mandatory logging, hermetic gateway tests

**Goal:** Make the slice demoable by hand, and make the system observable enough to debug.

**Done**
- Dev token endpoint: `com.contexthub.rag.dev` (`DevTokenController`, `DevTokenConfig`,
  `DevSecurityConfig`) — `GET /dev/token?tenant=<uuid>&subject=...`, 15-minute HS256 token,
  `@Profile("dev")` only, own `@Order(1)` chain. Tests: `DevTokenIntegrationTest`,
  `DevTokenDisabledTest`.
- Postman collection + environment under `docs/postman/` covering mint → gateway → direct →
  spoofed header → 401 cases.
- Logging added to `TenantContextFilter`, `TenantExceptionHandler`, `ChatController`,
  `IngestionController`, `DevTokenController`, both `JwtDecoderConfig`s, `SecurityConfig`,
  `GatewaySecurityConfig`; new gateway `web/RequestLoggingFilter` (route, status, duration).
- `rag-service/application.yml` console pattern renders `[%X{tenantId:--}]` on every line.
- Convention recorded: `AGENTS.md`, `.opencode/memory/PROJECT.md`, `DECISIONS.md` **D9**.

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
- `docs/adr/0000..0003` + `docs/adr/README.md` index — architecture shape, isolation model
  (pool + RLS), tenant from validated token, context propagation/failure matrix.
- **Gateway routing bug fixed:** the route used `StripPrefix=2`, which turned
  `/api/v1/rag/chat` into `/rag/chat` — a path the API does not serve. Replaced with
  `RewritePath=/api/v1/rag/(?<segment>.*), /api/v1/$\{segment}`, and added
  `RemoveRequestHeader=X-Tenant-Id` to the route.
- `rag-service/pom.xml`: `spring-boot-starter-security-oauth2-resource-server` plus
  `spring-boot-starter-test` and `spring-boot-starter-webmvc-test`.
- New `com.contexthub.rag.tenant`: `TenantId`, `TenantContext`, `TenantContextFilter`,
  `MissingTenantClaimException`, `InvalidTenantIdException`, `MissingTenantContextException`,
  `TenantExceptionHandler`.
- New `com.contexthub.rag.config`: `SecurityConfig`, `JwtDecoderConfig`, `JwtProperties`.
- `application.yml` / `application-dev.yml`: JWKS-or-secret trust anchor, fail-fast when unset.
- New `com.contexthub.gateway.config`: `GatewaySecurityConfig` (reactive, `ReactiveJwtDecoder`),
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
- Created `.opencode/memory/` with `PROJECT.md`, `STATE.md`, `DECISIONS.md`, `SESSION_LOG.md`.
- Created `AGENTS.md` with a read-at-start / update-at-end memory protocol.
- Created `opencode.json` with `instructions` so PROJECT/STATE/DECISIONS auto-load each session.
- Added `/save-context` and `/recall` commands.
- Added `.gitignore` for `target/`, `.idea/`, IDE and OS files.
- Recorded the existing scaffold state (modules, ports, routes, placeholder endpoints) in `PROJECT.md`.

**Decisions:** D6 (memory in repo). D1–D5 back-filled from the existing code and `plan`.

**Verified:** `instructions` auto-load confirmed — memory files were injected into the session after creation.

**Not done / next**
- Memory files are not committed yet; commit them with the scaffold.
- Follow the "Next steps" list in `STATE.md`, starting with the tenant model.

**Notes for next session**
- `README.md` is modified but uncommitted; `plan` is untracked and belongs to the user.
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
