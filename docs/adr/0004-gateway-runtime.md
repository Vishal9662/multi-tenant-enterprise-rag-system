# 0004 — Gateway runtime: Spring Cloud Gateway Server WebFlux

- **Status:** Accepted
- **Date:** 2026-11-11
- **Deciders:** Project owner
- **Related:** [0000](0000-architecture-shape.md) · [0002](0002-tenant-identity-from-token.md)

## Context

Spring Cloud Gateway ships two "Server" flavors (Gateway 5.0.x, which matches our Spring Cloud
2025.1.x train):

| Flavor | Starter | Config prefix | Runtime |
|---|---|---|---|
| **Server WebFlux** (current) | `spring-cloud-starter-gateway-server-webflux` | `spring.cloud.gateway.server.webflux` | Netty, non-blocking |
| **Server Web MVC** | `spring-cloud-starter-gateway-server-webmvc` | `spring.cloud.gateway.server.webmvc` | Tomcat/Jetty servlet, blocking |

Both share the route predicate / filter DSL, and both are current and supported — neither is
"legacy". The gateway's actual responsibilities are small:

1. Route `/api/v1/rag/**` → `rag-service` with `RewritePath` to `/api/v1/**`.
2. Drop the inbound `X-Tenant-Id` header (tenant comes from the token only — ADR-0002).
3. Validate the JWT; only actuator paths are public.
4. Emit one log line per proxied request.

The question: should the gateway move to the servlet (Web MVC) flavor — for a single, non-reactive
stack, and to pair with virtual threads on `rag-service` — or stay on WebFlux?

## Decision

Keep **Server WebFlux** for `context-hub-gateway`. Do not migrate to Server Web MVC.

Two facts drive it:

1. Every capability the gateway uses today exists in both flavors, so a migration buys no function.
2. A RAG chat endpoint is expected to stream answer tokens (SSE). Proxying long-lived streams is the
   WebFlux stack's native fit and its best-tested path; the servlet gateway can do it only with
   async-servlet care.

## Consequences

**Positive**
- The gateway keeps the reference implementation: fullest filter coverage, most documentation and examples.
- Streaming (SSE) responses stay a first-class path rather than a workaround.
- No migration work: security config, logging filter, tests, and route config stay as-is.

**Negative**
- Two runtime models in the system: reactive gateway, servlet `rag-service`. Contributors must know
  which module uses which.
- The gateway cannot reuse servlet-only libraries the API might adopt (Spring Session, servlet SAML
  filters, and similar).

**New obligations**
- Keep the gateway's reactive surface minimal and contained (currently one `GlobalFilter` plus one
  security config) so the reactive/imperative split stays cheap to reason about.
- Do not add a servlet starter (`spring-boot-starter-web`, Tomcat) to the gateway module, and do not
  add a reactive starter to `rag-service`.

## Alternatives considered

| Alternative | Why rejected |
|---|---|
| Server Web MVC (`spring-cloud-starter-gateway-server-webmvc`) | Same feature set for our needs and a smaller filter catalog; weaker fit for streaming responses; would force rewriting the security config, the request-logging filter, and the gateway tests for no functional gain. |
| Proxy Exchange gateway (Web MVC or WebFlux) | Intended for proxying from within an annotation-based handler, not a standalone edge gateway; less suited to centralizing auth and cross-cutting filters. |
| Nginx/Envoy edge with thin services | Extra infrastructure to learn and operate, with no driver at this stage (see ADR-0000). |

## When to revisit

- Streaming is dropped from the product and the team wants a single servlet + virtual-thread stack.
- The edge needs a servlet-only library that has no reactive equivalent.
- Web MVC filter coverage reaches parity and the gateway's reactive surface grows enough to matter.

## Verification

- Gateway tests continue to prove the route rewrite (`/api/v1/rag/**` → `/api/v1/**`), that an
  inbound `X-Tenant-Id` is dropped, and that a token-less request gets `401`.
- `mvn dependency:tree` for `context-hub-gateway` shows no servlet starter (no Tomcat /
  `spring-boot-starter-web`).
- A streaming smoke test (SSE) through the gateway to a stub downstream succeeds before the chat
  endpoint streams for real.
