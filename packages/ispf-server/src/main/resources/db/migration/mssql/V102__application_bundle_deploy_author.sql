-- Twin of postgresql/V102. NULL on rows written before V102 means "not recorded".
-- actor_kind: human_ui | api_token | ai_agent | system | unknown.
IF COL_LENGTH('application_bundle_deployments', 'deployed_by') IS NULL
    ALTER TABLE application_bundle_deployments ADD deployed_by VARCHAR(128);
IF COL_LENGTH('application_bundle_deployments', 'actor_kind') IS NULL
    ALTER TABLE application_bundle_deployments ADD actor_kind VARCHAR(32);
