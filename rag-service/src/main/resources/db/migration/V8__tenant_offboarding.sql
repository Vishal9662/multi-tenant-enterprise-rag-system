-- Terminal tenant offboarding.
--
-- Offboarding is a two-step flow: the admin request suspends the tenant immediately (access stops
-- on the next request), then a retrying purge removes tenant-owned data before the tenant becomes
-- DELETED. These columns are global control-plane state; they do not belong to tenant-owned tables
-- and therefore carry no RLS policy.
ALTER TABLE tenants
    ADD COLUMN offboarding_requested_at     TIMESTAMPTZ,
    ADD COLUMN offboarding_reason           TEXT,
    ADD COLUMN offboarding_correlation_id   TEXT,
    ADD COLUMN offboard_attempts            INTEGER NOT NULL DEFAULT 0,
    ADD COLUMN offboard_next_attempt_at     TIMESTAMPTZ,
    ADD COLUMN last_purge_error             TEXT,
    ADD CONSTRAINT tenants_offboard_attempts_check CHECK (offboard_attempts >= 0),
    ADD CONSTRAINT tenants_offboarding_request_consistent CHECK (
        (offboarding_requested_at IS NULL
            AND offboarding_reason IS NULL
            AND offboarding_correlation_id IS NULL)
        OR (offboarding_requested_at IS NOT NULL
            AND length(btrim(offboarding_reason)) > 0
            AND length(btrim(offboarding_correlation_id)) > 0)
    );

-- Drives the purge job: only tenants with a pending offboarding are ever scanned.
CREATE INDEX tenants_offboarding_due_idx
    ON tenants (offboard_next_attempt_at)
    WHERE offboarding_requested_at IS NOT NULL AND status <> 'DELETED';
