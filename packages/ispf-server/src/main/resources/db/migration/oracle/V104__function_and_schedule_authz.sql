-- Twin of postgresql/V104.
ALTER TABLE application_functions ADD (owner VARCHAR2(255 CHAR));
ALTER TABLE application_functions ADD (run_as NUMBER(1) DEFAULT 0 NOT NULL CHECK (run_as IN (0, 1)));
ALTER TABLE platform_schedules ADD (owner VARCHAR2(255 CHAR));
ALTER TABLE blueprint_definitions ADD (rules_author VARCHAR2(255 CHAR));

-- Upgrade backfill: see postgresql/V104.
UPDATE platform_schedules SET owner = 'ispf:system' WHERE owner IS NULL;

UPDATE application_functions af
SET owner = (
    SELECT MAX(d.deployed_by) KEEP (DENSE_RANK LAST ORDER BY d.deployed_at)
    FROM application_bundle_deployments d
    WHERE d.app_id = af.app_id
      AND d.deployed_by IS NOT NULL
      AND (d.actor_kind IS NULL OR d.actor_kind <> 'system')
)
WHERE af.owner IS NULL;

CREATE TABLE platform_upgrade_tasks (
    task_id    VARCHAR2(128 CHAR) NOT NULL PRIMARY KEY,
    created_at TIMESTAMP(6) DEFAULT LOCALTIMESTAMP NOT NULL
);

INSERT INTO platform_upgrade_tasks (task_id) VALUES ('v104-automation-owner-backfill');
