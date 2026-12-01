# VHG Intelligence — Decision Log

> Append-only. One entry per decision: context, choice, rationale, alternatives rejected.
> Newest entries at the bottom.

## D1 — Java 21 + Spring Boot 4.1.1 parent POM

- **Context:** Need a modern Spring baseline for gateway + services.
- **Decision:** Use `spring-boot-starter-parent:4.1.1` with `java.version=21`.
- **Rationale:** Virtual threads, records, pattern matching; single dependency management point.
- **Rejected:** Per-module version management (drift), older Boot 3.x (no reason to start behind).

## D2 — Spring Cloud Gateway (WebFlux) as the single entry point

- **Context:** Clients need one base URL; services should stay internal.
- **Decision:** `rag-gateway` on port 8080, reactive Gateway, routes `/api/v1/rag/**`
  to `rag-service` with `StripPrefix=2`.
- **Rationale:** Non-blocking edge, easy path-based routing, standard Spring Cloud integration.
- **Consequences:** Gateway is reactive (WebFlux) while `rag-service` is MVC — don't mix servlet
  dependencies into the gateway. Route predicates will need tenant/auth filters later.
- **Rejected:** Nginx/Envoy (extra infra to learn), direct client-to-service calls (no single boundary).

## D3 — Maven multi-module reactor at the repo root

- **Context:** Multiple deployables sharing BOM and versions.
- **Decision:** Root `../../pom.xml` with `packaging=pom`, modules `rag-gateway`, `rag-service`.
- **Rationale:** One `mvn verify` builds everything; shared dependency management.
- **Rejected:** Gradle (team familiarity), separate repos per service (premature for this stage).

## D4 — `rag-service` owns the current API surface

- **Context:** README describes separate ingestion and RAG query services.
- **Decision:** For now, both `POST /api/v1/chat` and document endpoints live in `rag-service`
  (`com.vhgintelligence.rag`), with `/api/v1` as the base path.
- **Rationale:** Keeps the first working slice small; split later when ingestion load justifies it.
- **Revisit when:** ingestion throughput or scaling needs diverge from query latency needs.

## D5 — AI tooling: OpenCode

- **Context:** The user wanted a free, chat-driven coding agent (see `plan`).
- **Decision:** Use OpenCode for development sessions.
- **Rationale:** Free access, terminal-native, supports project instructions and commands.

## D6 — Session memory stored in the repo, not in the chat

- **Context:** Chat sessions are stateless; the user wants continuity across sessions.
- **Decision:** Keep durable memory in `` (`PROJECT.md`, `STATE.md`,
  `DECISIONS.md`, `SESSION_LOG.md`), auto-loaded via `instructions` in `opencode.json`,
  with a read/update protocol in `AGENTS.md` and `/save-context` + `/recall` commands.
- **Rationale:** Versioned with the code, reviewable in PRs, works for any agent or teammate,
  survives model/tool changes. No secrets stored.
- **Rejected:** Relying on model memory (doesn't exist), external notes app (out of sync with code),
  dumping everything into `../../AGENTS.md` (would bloat every prompt).

## D7 — Step-by-step interaction, short responses

- **Context:** Long, all-at-once answers are hard to review and slow the user down.
- **Decision:** Work one step at a time, pause for confirmation, keep replies short (a few lines
  plus the next action). Recorded in the "Response style" section of `../../AGENTS.md`.
- **Rationale:** Easier to steer, less wasted output, clearer checkpoints.
- **Rejected:** Full plans in one message (overwhelming, invites rubber-stamping).

## D8 — Architecture shape: 3 deployables, ADRs as the record

- **Context:** Question of whether to expand into finer-grained microservices "to match market standards".
- **Decision:** Gateway + `rag-api` (modular monolith) + `ingestion-worker`. Detailed rationale,
  consequences, and rejected alternatives live in `../adr/0000-architecture-shape.md`;
  ADRs under `docs/adr/` are the authoritative design record from now on.
- **Rationale:** Only one split has a measurable driver (ingestion scaling/failure isolation).
  Modular monolith + selective extraction is the current industry default.
- **Rejected:** 4+ fine-grained services (no independent driver), single monolith without a gateway.

## D9 — Logging is part of every code change

- **Context:** An access-controlled, multi-tenant system is undebuggable without knowing *which
  tenant* a line belongs to, and a demo repo is judged on operational maturity.
- **Decision:** Every change adds logs at its boundaries. `rag-service` puts the tenant ID in
  MDC (`TenantContextFilter`) and the console pattern renders `[tenantId]` on every line.
  The gateway logs one line per proxied request with route, status, and duration via a
  `GlobalFilter`. Levels follow the outcome: INFO success, WARN client error or degraded
  fallback, ERROR server fault or fail-fast abort.
- **Rationale:** Correlatable lines without a tracing stack yet; severity-based alerting works
  before metrics exist; zero-cost to keep as the system grows.
- **Consequences:** MDC is thread-local like `TenantContext`, so any async path must copy both.
  Never log secrets, bearer tokens, or tenant content — log IDs, sizes, and counts.
- **Rejected:** Structured JSON logging now (no log aggregator to consume it yet),
  full OpenTelemetry tracing (right answer later, too much for Phase 1), logging request bodies
  (leaks confidential tenant content into log storage).

## D10 — Gateway stays on Spring Cloud Gateway Server WebFlux (not Web MVC)

- **Context:** Gateway 5.0.x ships two flavors — Server WebFlux (Netty, current) and Server Web MVC
  (servlet/Tomcat). Asked whether the servlet flavor is a better fit, especially alongside virtual
  threads on `rag-service`.
- **Decision:** Keep **Server WebFlux** for `rag-gateway`; do not migrate. Full rationale and
  the comparison table live in `../adr/0004-gateway-runtime.md`.
- **Rationale:** Both flavors cover everything the gateway does today (route + rewrite, header strip,
  JWT auth, request logging), so a migration adds no capability; WebFlux is the reference
  implementation with fuller filter coverage and the better fit for streaming (SSE) chat responses;
  the gateway's reactive surface is tiny (one `GlobalFilter` + one security config).
- **Consequences:** Two runtime models remain (reactive gateway, servlet API). Never add a servlet
  starter to the gateway or a reactive starter to `rag-service`. Revisit if streaming is dropped or
  the edge needs a servlet-only library.
- **Rejected:** Server Web MVC (no functional gain, weaker streaming fit, rewrite cost of security
  config + logging filter + tests), Proxy Exchange gateway (not a standalone edge), Nginx/Envoy
  (extra infra, no driver — see D2).

## D11 — Virtual threads for `rag-service` request processing

- **Context:** The servlet API's concurrency limit is its bounded platform-thread pool, not the
  servlet API itself. The RAG path is I/O-bound (pgvector search, embedding call, LLM call), and
  Java 21 (D1) ships virtual threads. Question: how does the servlet API keep up now that the
  gateway stays reactive (D10)?
- **Decision:** Enable `spring.threads.virtual.enabled: true` in `rag-service`. Tomcat dispatches
  each request on its own virtual thread. Full rationale in `../adr/0005-virtual-threads-rag-service.md`.
- **Rationale:** Removes the thread-pool ceiling for I/O-bound work with one property and no
  dependency changes, while keeping simple blocking code. `TenantContext` and the `tenantId` MDC
  (D9, ADR-0003) keep working because each request still gets its own thread.
- **Consequences:** On Java 21, `synchronized` pins a virtual thread (fixed by JEP 491 in Java 24) —
  watch hot-path libraries. Never pool virtual threads. No gain for CPU-bound work.
- **Rejected:** WebFlux rewrite of `rag-service` (reactive-through-the-whole-service, mixes badly
  with JPA/JDBC), raising `server.tomcat.threads.max` (memory cost, not a fix), manual async servlet
  (`DeferredResult`/`Callable`), doing nothing (leaves the ceiling where it hurts most).

## D13 — Module name stays `rag-service` (no rename to `rag-api`)

- **Context:** ADR-0000 and prior session notes listed "rename `rag-service` → `rag-api`" as a
  follow-up, to match the ADR's nomenclature.
- **Decision:** Keep the module directory and artifactId as `rag-service`. The package stays
  `com.vhgintelligence.rag`. Where ADR-0000 says `rag-api`, read it as the logical role, not the
  Maven artifact name.
- **Rationale:** User preference; the rename was cosmetic (no behavioural or deployable change) and
  touches POMs, IDE config, docs, and every script reference for zero functional gain.
- **Consequences:** Docs referring to `rag-api` are conceptual. Any new module added later (e.g. the
  ingestion worker) should be named for its job, and ADR-0000 should be read with this note.
- **Rejected:** Renaming to `rag-api` (pure churn), keeping the follow-up open as a pending task
  (it would resurface every session).

## D14 — Edge request logging is a `WebFilter`, not a gateway `GlobalFilter`

- **Context:** A smoke test (2026-11-12) showed unauthenticated requests leaving no trace in the
  gateway log: Spring Security rejects with 401 before any route matches, so a `GlobalFilter` never
  runs. An access-controlled system that cannot show who was turned away at the door is hard to
  defend operationally (D9).
- **Decision:** `web/RequestLoggingFilter` implements `WebFilter` with `Ordered.HIGHEST_PRECEDENCE`.
  Spring Security's chain proxy runs at -100, so this filter wraps security and logs every exchange,
  including 401/403. Route id is looked up at completion time (`route=-` when none matched).
  Actuator successes log at DEBUG, everything else by status class.
- **Rationale:** One line per exchange with no duplicated logging, no custom security entry point,
  and no dependency on Spring Security internals; the level mapping from D9 stays intact.
- **Consequences:** The filter now measures security overhead too, and serves actuator requests it
  previously ignored. Do not convert it back to a `GlobalFilter`. If a custom
  `ServerAuthenticationEntryPoint` is added later, it must not log the same event again.
- **Rejected:** Logging inside a custom entry point / access-denied handler (two more beans, only
  covers security, easy to bypass); a second "access log" filter before security (duplicate lines).

## D15 — Two database identities, fail-closed tenant GUC, Docker-required DB tests

- **Context:** Phase 2 needed persistence that enforces tenant isolation in the database, not just
  in Java. ADR-0001 prescribes a pool model with row-level security; the question was how to wire
  it so a config slip cannot silently disable the guarantee, and how tests prove it.
- **Decision:**
  1. **Two identities, always.** The service connects as `vhg_app` (`spring.datasource.*`) — no
     superuser, no `BYPASSRLS`, no DDL. Flyway migrates as `vhg_owner` (`spring.flyway.user`).
     `config/DatabaseStartupCheck` logs the effective role, `row_security`, and policy count at
     startup, so a datasource pointed at the owner is visible immediately.
  2. **Fail closed in SQL.** Every policy compares against
     `nullif(current_setting('app.tenant_id', true), '')::uuid`. Missing context → `NULL` → zero
     rows; a malformed value → cast error (loud, not silent).
  3. **Tests run as the application role,** against one shared Testcontainers `pgvector` instance
     bootstrapped with the same `01-roles.sh` Compose uses. Docker is required for the suite.
  4. **A meta-test guards the checklist** — every table with a `tenant_id` column must have RLS
     enabled, forced, and ≥4 policies, so a new migration cannot quietly skip it.
- **Rationale:** The isolation guarantee is only as strong as the role the connection uses, and the
  cheapest way to break it is a copy-pasted policy or a datasource override. The startup log turns
  that into an observation; the meta-test turns a forgotten policy into a red build.
- **Consequences:** The full suite needs Docker (documented in `PROJECT.md`). Local `vhg_owner` is a
  superuser, but `FORCE ROW LEVEL SECURITY` still constrains a non-superuser owner, so the setup
  stays meaningful if the owner role is demoted later. Migrations are additive; `V1` must never be
  edited because it is already applied in the Compose volume.
- **Rejected:** Connecting as the owner with RLS "relying on discipline" (one config slip = full
  cross-tenant read); trusting `where tenant_id = ?` in Java only (misses joins, reports, future
  endpoints); H2 or an embedded DB for tests (no RLS, no pgvector, proves nothing); setting the GUC
  with `SET` instead of `SET LOCAL` (leaks to the next request on a pooled connection);
  bootstrapping the test container with an inline SQL copy (drifts from Compose).

## D16 — Tests paused until explicitly resumed

- **Context:** Phase 2 has a lot of mechanical work left (`chunks`, tenant GUC plumbing, repository
  and service layers) and the user wants the time spent writing code rather than tests.
- **Decision:** Do not write or update test cases from 2026-11-14 until the user lifts the pause.
  Existing tests stay in the build and must keep passing. Every gap is listed in `STATE.md`
  ("Known issues") so it is not lost.
- **Rationale:** Explicit, visible deviation beats silently letting coverage rot; keeping the pause
  in memory files means the next session does not re-litigate it.
- **Consequences:** `chunks` and the tenant-GUC plumbing land untested; the meta-test that scans
  every `tenant_id` table will only run when tests are next run. Tests are batched afterwards.
- **Rejected:** Writing tests anyway (ignores the instruction), dropping the convention entirely
  (the next session would write tests again and the user would have to repeat the rule).

## D17 — Original files use an S3-compatible object store

- **Context:** Original uploads must remain available for reprocessing, without storing large
  binaries in PostgreSQL or binding ingestion logic to one object-store vendor.
- **Decision:** Use the AWS SDK for Java 2.x S3 client behind `DocumentObjectStore`; run SeaweedFS
  `weed mini` in local Docker Compose. Keep metadata/lifecycle in RLS-protected `documents` and
  embeddings in `chunks`. Full rationale is in [ADR-0006](../adr/0006-document-object-storage.md).
- **Rationale:** SeaweedFS provides an actively released, S3-compatible service with a one-command
  local mode and a path to a distributed deployment. The adapter keeps the application boundary
  portable.
- **Consequences:** S3 and PostgreSQL writes need explicit lifecycle states and compensation; local
  single-node mode is not the production durability design.
- **Rejected:** MinIO Community as the default (upstream image is no longer maintained), Garage
  (the features it currently lacks are useful for enterprise document retention and protection),
  storing document binaries in PostgreSQL (unnecessary coupling and backup growth).

## D18 - Transactional outbox relay uses restricted database functions

- **Context:** The outbox must be polled across tenants while application table access remains
  fail-closed under RLS.
- **Decision:** Record `DOCUMENT_STORED` in the same tenant transaction as the `STORED` transition;
  claim, acknowledge, and retry through narrow `SECURITY DEFINER` functions and publish versioned
  Kafka messages.
- **Rationale:** Global reads as `vhg_app` are blocked by RLS; connecting the relay as schema owner
  grants too much. The function boundary exposes only event metadata.
- **Consequences:** Delivery is at least once, so consumers must be idempotent. Full rationale is in
  [ADR-0007](../adr/0007-outbox-to-kafka-relay.md).
- **Rejected:** Publish from the upload request (dual-write loss window); owner credentials for the
  relay (overprivileged).

## D19 - Local BGE-M3 embeddings

- **Context:** The user wants a free Hugging Face embedding model, no Ollama, and the current
  pgvector column is `vector(1536)`.
- **Decision:** Use MIT-licensed `BAAI/bge-m3` through local CPU FlagEmbedding; migrate the column
  to 1024 dimensions. Hosted Hugging Face inference is not configured.
- **Rationale:** BGE-M3 dense vectors are 1024D and its weights can run locally without a paid
  inference service. Local execution also avoids sending uploaded document text to a hosted model.
- **Consequences:** The 2.27 GB model consumes local CPU/RAM; schema migration must guard old vectors
  and all existing rows would need re-embedding before a dimension switch.
- **Rejected:** Hosted inference (no reliable free allowance for free accounts), Gemini free tier
  (provider use of content may improve Google products), Ollama (user preference).
- **Details:** [ADR-0008](../adr/0008-local-bge-m3-embeddings.md).

## D20 - Use Boot 4 integration starters, not bare third-party dependencies

- **Context:** `rag-service` failed to start: `OutboxPublisher` required a `KafkaTemplate`, but only
  `org.springframework.kafka:spring-kafka` was declared. It compiles but provides no Boot
  auto-configuration, so no `KafkaTemplate` bean is created. The same trap already bit Flyway.
- **Decision:** Declare `org.springframework.boot:spring-boot-starter-kafka` for Kafka and keep
  `spring-boot-starter-flyway` + `flyway-database-postgresql` for migrations. Do not replace a Boot
  starter with its bare upstream library just because the code compiles.
- **Rationale:** Since Boot 4, auto-configuration ships in separate `spring-boot-*` modules; the
  starter is the only declaration that guarantees the beans applications inject.
- **Consequences:** Startup now reaches `Started RagServiceApplication`; Kafka connectivity warnings
  are a separate runtime concern. Any new integration must be checked for the same split before
  relying on auto-configured beans.
- **Rejected:** Adding a hand-written `KafkaTemplate`/`ProducerFactory` bean (works around the
  missing autoconfiguration but duplicates Boot's setup and silently drifts from `spring.kafka.*`).
