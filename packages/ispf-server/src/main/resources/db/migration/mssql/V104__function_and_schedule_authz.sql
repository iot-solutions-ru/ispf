-- Twin of postgresql/V104.
IF COL_LENGTH('application_functions', 'owner') IS NULL
    ALTER TABLE application_functions ADD owner VARCHAR(255);
GO
IF COL_LENGTH('application_functions', 'run_as') IS NULL
    ALTER TABLE application_functions ADD run_as BIT NOT NULL DEFAULT 0;
GO
IF COL_LENGTH('platform_schedules', 'owner') IS NULL
    ALTER TABLE platform_schedules ADD owner VARCHAR(255);
GO
IF COL_LENGTH('blueprint_definitions', 'rules_author') IS NULL
    ALTER TABLE blueprint_definitions ADD rules_author VARCHAR(255);
GO

-- Upgrade backfill: see postgresql/V104.
UPDATE platform_schedules SET owner = 'ispf:system' WHERE owner IS NULL;
GO

UPDATE af
SET owner = (
    SELECT TOP 1 d.deployed_by
    FROM application_bundle_deployments d
    WHERE d.app_id = af.app_id
      AND d.deployed_by IS NOT NULL
      AND (d.actor_kind IS NULL OR d.actor_kind <> 'system')
    ORDER BY d.deployed_at DESC
)
FROM application_functions af
WHERE af.owner IS NULL;
GO

IF OBJECT_ID(N'platform_upgrade_tasks', N'U') IS NULL
BEGIN
    CREATE TABLE platform_upgrade_tasks (
        task_id    VARCHAR(128) NOT NULL PRIMARY KEY,
        created_at DATETIME2    NOT NULL DEFAULT CURRENT_TIMESTAMP
    );
END
GO

INSERT INTO platform_upgrade_tasks (task_id) VALUES ('v104-automation-owner-backfill');
GO
