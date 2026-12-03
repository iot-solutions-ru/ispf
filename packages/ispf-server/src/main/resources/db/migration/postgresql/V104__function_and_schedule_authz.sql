-- Add owner and explicit admin-only runAs elevation metadata for deployed application functions,
-- plus author/owner attribution for legacy platform schedules.
ALTER TABLE application_functions
    ADD COLUMN IF NOT EXISTS owner VARCHAR(255);

ALTER TABLE application_functions
    ADD COLUMN IF NOT EXISTS run_as BOOLEAN NOT NULL DEFAULT FALSE;

ALTER TABLE platform_schedules
    ADD COLUMN IF NOT EXISTS owner VARCHAR(255);

-- Server-recorded author of the last save of a custom blueprint; binding rules materialized from it with no
-- caller (startup sync, platform deploys) run as this principal. Pre-V104 rows stay NULL.
ALTER TABLE blueprint_definitions
    ADD COLUMN IF NOT EXISTS rules_author VARCHAR(255);

-- Upgrade backfill (CHANGELOG "Upgrade notes").
-- Legacy platform_schedules rows ran as trusted system code (platform rows) or with the tenant's own
-- rights (tenant rows). The server-only owner 'ispf:system' keeps that: admin for platform rows,
-- capped to tenant-admin inside the row's tenant.
UPDATE platform_schedules SET owner = 'ispf:system' WHERE owner IS NULL;

-- Every pre-V104 deployed function has run_as = FALSE, so its owner only feeds edit guards: use the
-- app's latest human deployer recorded by V102, else leave it unowned.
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

-- Tree automations (schedules, workflows, correlators, process programs) and binding rules store their
-- owner in object variables. The server backfills them once, on the first start with RBAC enabled
-- (AutomationOwnerBackfill), and then deletes this row.
CREATE TABLE IF NOT EXISTS platform_upgrade_tasks (
    task_id    VARCHAR(128) PRIMARY KEY,
    created_at TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP
);

INSERT INTO platform_upgrade_tasks (task_id) VALUES ('v104-automation-owner-backfill');
