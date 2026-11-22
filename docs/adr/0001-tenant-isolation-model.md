# 0001 — Tenant isolation model: pool model with PostgreSQL RLS

- **Status:** Accepted
- **Date:** 2026-11-01
- **Related:** [0000](0000-architecture-shape.md) · [0002](0002-tenant-identity-from-token.md)

## Context

VHG Intelligence stores documents and their vector chunks for many organizations in one platform.
A cross-tenant read is the worst possible failure: it is a security incident, not a bug.
Isolation must therefore survive human error — a forgotten `WHERE tenant_id = ?` should not
leak data.

Three industry models exist:

| Model | Isolation | Cost per tenant | Migration cost | Fits when |
|---|---|---|---|---|
| **Pool** (shared schema, `tenant_id`) | Logical, enforced by code + RLS | Near zero | One schema | Many small/medium tenants |
| **Bridge** (schema per tenant) | Stronger, DB-enforced by namespace | Low | N migrations per change | Dozens of tenants needing custom schema |
| **Silo** (database per tenant) | Physical | High | N deployments | Regulated, few, large tenants |

VHG Intelligence targets many organizations of modest size on a single deployment, with tenant
isolation as a *product* requirement rather than a per-customer infrastructure commitment.

## Decision

Adopt the **pool model** with **defense in depth**:

1. Every tenant-owned table carries `tenant_id UUID NOT NULL` as the leading column of its
   primary access indexes.
2. Application queries are always tenant-scoped explicitly — the tenant is never optional.
3. PostgreSQL **row-level security** is enabled on every tenant-owned table, with a policy
   comparing `tenant_id` to `current_setting('app.tenant_id')::uuid`.
4. Each transaction sets the tenant with `SET LOCAL app.tenant_id = ...` inside the
   transaction, so the value cannot leak across pooled connections.
5. The application connects as a role that is **not** the table owner and has no
   `BYPASSRLS`, so RLS actually applies.
6. Vector search (`pgvector`) filters on `tenant_id` *before* ranking, never after.

## Consequences

**Positive**
- One schema, one migration path, near-zero cost to onboard a tenant.
- A missing application filter still returns zero rows instead of another tenant's data.
- Isolation is provable with a test: connect as the app role, set tenant A, read tenant B → 0 rows.

**Negative**
- Every query and index must account for `tenant_id`; forgetting it is a review defect.
- RLS adds planner work; large tenants share resources (noisy-neighbour risk).
- `SET LOCAL` must be tied to the transaction boundary — a misconfigured pool silently
  reverts to "no tenant", which must fail closed rather than return all rows.

**New obligations**
- Migration checklist: `tenant_id` + index + RLS policy + policy test for every new table.
- A dedicated integration test suite runs against a non-owner role (Testcontainers).
- Connection-pool configuration is reviewed whenever the pool implementation changes.

## Alternatives considered

| Alternative | Why rejected |
|---|---|
| Application-level filtering only | One forgotten predicate is a breach; no second line of defense. |
| Schema per tenant | Migration fan-out and connection-pool pressure for a large, low-touch tenant base. |
| Database per tenant | Operationally disproportionate for a solo project; revisit only for regulated enterprise tiers. |
| Separate vector store namespace per tenant | Splits the source of truth from metadata and complicates transactional consistency. |
