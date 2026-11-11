# 0005 — Virtual threads for `rag-service` request processing

- **Status:** Accepted
- **Date:** 2026-11-11
- **Deciders:** Project owner
- **Related:** [0003](0003-tenant-context-propagation.md) · [0004](0004-gateway-runtime.md)

## Context

`rag-service` runs on the servlet stack (Spring MVC / Tomcat) with the default thread-per-request
model, backed by a **bounded platform-thread pool**. That ceiling — not the servlet API — is what
limits concurrency, and the RAG path is heavily I/O-bound:

| Call | Nature |
|---|---|
| Vector / similarity search (pgvector) | Blocking DB round-trip |
| Embedding the question | Blocking HTTP call to the embedding provider |
| Answer generation | Blocking HTTP call to the LLM, often seconds long |

Java 21 (our baseline, ADR-0000) ships **virtual threads**, and Spring Boot supports them with a
single property. This was considered alongside the gateway runtime question in ADR-0004: the
gateway stays reactive, so how does the servlet API keep up?

## Decision

Enable **virtual threads** for `rag-service` request processing:

```yaml
spring:
  threads:
    virtual:
      enabled: true
```

Tomcat then dispatches each request on its own virtual thread. The gateway (ADR-0004) is unchanged
and stays on Server WebFlux.

## Consequences

**Positive**
- The bounded platform-thread pool stops being the concurrency limit; thousands of in-flight
  blocking calls are cheap, so the I/O-bound RAG path scales without a reactive rewrite.
- Code stays simple and imperative — the blocking style our team and libraries already use.
- `TenantContext` and the `tenantId` MDC keep working unchanged: virtual threads still give each
  request its own thread, so the `ThreadLocal` model from ADR-0003 is unaffected for request scope.
- One property, no dependency changes.

**Negative**
- On Java 21, a virtual thread that parks inside a `synchronized` block is **pinned** to its
  carrier thread (addressed by JEP 491 in Java 24). Libraries that synchronize on hot paths can
  silently negate the benefit — must be watched when adding dependencies.
- Virtual threads are not a speed-up for CPU-bound work; they only help when threads block.
- Pooling virtual threads is an anti-pattern; do not wrap them in a fixed-size executor.

**New obligations**
- Any future `@Async` / executor must not pool virtual threads, and must keep copying tenant
  context per ADR-0003.
- Re-check pinning when a new dependency is introduced on a request path (flag `jdk.tracePinnedThreads`
  when investigating).

## Alternatives considered

| Alternative | Why rejected |
|---|---|
| Rewrite `rag-service` on WebFlux | Forces reactive code through the whole service for a concurrency win that virtual threads deliver with one property. Mixing reactive and JPA/JDBC is a known footgun. |
| Tune the platform-thread pool (raise `server.tomcat.threads.max`) | Trades throughput for memory; thousands of platform threads are expensive, and it is a moving target, not a fix. |
| Async servlet (`DeferredResult` / `Callable`) | Manual async plumbing and context propagation for the same result virtual threads give transparently. |
| Do nothing | Leaves the concurrency ceiling in place on the exact path (LLM calls) where it hurts most. |

## Verification

- `VirtualThreadIntegrationTest` starts a real Tomcat and asserts the request is dispatched on a
  virtual thread (`Thread.currentThread().isVirtual()`), not just that the property is set.
- Existing tenant/security tests continue to pass, proving context and MDC behaviour is unchanged.
