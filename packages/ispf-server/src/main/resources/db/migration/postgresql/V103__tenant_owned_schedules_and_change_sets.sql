-- Owner tenant of legacy platform schedules and change-sets. NULL = platform-owned:
-- rows written before V103 stay platform-only (tenant accounts no longer see or run them).
ALTER TABLE platform_schedules
    ADD COLUMN IF NOT EXISTS tenant_id VARCHAR(128);
CREATE INDEX IF NOT EXISTS idx_platform_schedules_tenant ON platform_schedules (tenant_id);
ALTER TABLE platform_change_sets
    ADD COLUMN IF NOT EXISTS tenant_id VARCHAR(128);
CREATE INDEX IF NOT EXISTS idx_platform_change_sets_tenant ON platform_change_sets (tenant_id);
