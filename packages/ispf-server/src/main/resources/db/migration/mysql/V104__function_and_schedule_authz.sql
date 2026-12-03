-- Twin of postgresql/V104.
ALTER TABLE application_functions ADD COLUMN owner VARCHAR(255);
ALTER TABLE application_functions ADD COLUMN run_as BOOLEAN NOT NULL DEFAULT 0;
ALTER TABLE platform_schedules ADD COLUMN owner VARCHAR(255);
ALTER TABLE blueprint_definitions ADD COLUMN rules_author VARCHAR(255);

-- Upgrade backfill: see postgresql/V104.
UPDATE platform_schedules SET owner = 'ispf:system' WHERE owner IS NULL;

UPDATE application_functions
SET owner = (
    SELECT d.deployed_by
    FROM application_bundle_deployments d
    WHERE d.app_id = application_functions.app_id
      AND d.deployed_by IS NOT NULL
      AND (d.actor_kind IS NULL OR d.actor_kind <> 'system')
    ORDER BY d.deployed_at DESC
    LIMIT 1
)
WHERE owner IS NULL;

CREATE TABLE IF NOT EXISTS platform_upgrade_tasks (
    task_id    VARCHAR(128) NOT NULL PRIMARY KEY,
    created_at DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6)
);

INSERT INTO platform_upgrade_tasks (task_id) VALUES ('v104-automation-owner-backfill');
