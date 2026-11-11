# 0002 — Tenant identity comes from a validated token, never from a header

- **Status:** Accepted
- **Date:** 2026-11-01
- **Related:** [0000](0000-architecture-shape.md) · [0001](0001-tenant-isolation-model.md) · [0003](0003-tenant-context-propagation.md)

## Context

The platform must know which tenant a request belongs to *before* any data access. Candidates:

- a client-supplied header (`X-Tenant-Id`),
- a claim inside an OAuth2/OIDC access token,
- an API key mapped to a tenant,
- a server-side session.

A client-supplied header is trivially spoofable, and any service reachable directly
(e.g. `rag-api` on :8081) would trust it. Because tenant identity is the authorization
boundary for every query, deriving it from unverified input is a design defect.

## Decision

Derive tenant identity **only** from the `tenant_id` claim of a **validated** JWT:

1. Clients authenticate against an OIDC provider and receive an access token containing
   `tenant_id` (UUID) and `sub`.
2. The **gateway** validates the token and forwards the original `Authorization` header.
   It strips any inbound `X-Tenant-Id` so a spoofed value cannot reach a downstream service.
3. **Every service validates the token independently** (`oauth2ResourceServer().jwt()`).
   A direct call to `rag-api` therefore cannot forge a tenant.
4. Tenant is never read from a header, path, query parameter, or request body — including
   when a header is present. Headers are for observability only.
5. Local development uses an HS256 secret plus a dev-only token endpoint; any deployed
   environment uses a JWKS URI. The service fails fast at startup if neither is configured.

## Consequences

**Positive**
- One trust anchor: the signature. No custom crypto, no shared tenant header to police.
- Defense in depth: compromising the gateway alone does not grant a forged tenant.
- Token claims can later carry roles/scopes for per-tenant authorization without redesign.

**Negative**
- Every service needs issuer/keys configuration; key rotation becomes an operational concern.
- A token is a bearer credential — transport must be TLS, lifetimes short.
- Local development needs a token source (dev endpoint or CLI), which must never ship enabled
  outside the `dev` profile.

**New obligations**
- Startup validation of JWT configuration (fail closed, clear message).
- Tests that prove a spoofed `X-Tenant-Id` is ignored and that a token from tenant A
  cannot read tenant B's resources.

## Alternatives considered

| Alternative | Why rejected |
|---|---|
| Trust `X-Tenant-Id` from the gateway | Any direct call to the service bypasses the check; one misconfiguration becomes a breach. |
| Custom HMAC-signed internal header | Hand-rolled crypto and a second secret to rotate, for no gain over re-validating the JWT. |
| API key per tenant | Viable for server-to-server clients, but weaker story for user identity and scopes; could be added later as an additional grant type. |
| Server-side session | Stateful services and sticky sessions conflict with horizontal scaling of the query path. |
