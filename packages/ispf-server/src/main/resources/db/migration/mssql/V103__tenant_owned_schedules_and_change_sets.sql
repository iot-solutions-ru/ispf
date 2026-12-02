-- Twin of postgresql/V103. NULL = platform-owned; rows written before V103 stay platform-only.
IF COL_LENGTH('platform_schedules', 'tenant_id') IS NULL
    ALTER TABLE platform_schedules ADD tenant_id VARCHAR(128);
GO
IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = 'idx_platform_schedules_tenant'
               AND object_id = OBJECT_ID('platform_schedules'))
    CREATE INDEX idx_platform_schedules_tenant ON platform_schedules (tenant_id);
GO
IF COL_LENGTH('platform_change_sets', 'tenant_id') IS NULL
    ALTER TABLE platform_change_sets ADD tenant_id VARCHAR(128);
GO
IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = 'idx_platform_change_sets_tenant'
               AND object_id = OBJECT_ID('platform_change_sets'))
    CREATE INDEX idx_platform_change_sets_tenant ON platform_change_sets (tenant_id);
GO
