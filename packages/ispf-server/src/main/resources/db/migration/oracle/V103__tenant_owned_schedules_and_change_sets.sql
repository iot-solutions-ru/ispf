-- Twin of postgresql/V103. NULL = platform-owned; rows written before V103 stay platform-only.
ALTER TABLE platform_schedules ADD (tenant_id VARCHAR2(128 CHAR));
CREATE INDEX idx_platform_schedules_tenant ON platform_schedules (tenant_id);
ALTER TABLE platform_change_sets ADD (tenant_id VARCHAR2(128 CHAR));
CREATE INDEX idx_platform_change_sets_tenant ON platform_change_sets (tenant_id);
