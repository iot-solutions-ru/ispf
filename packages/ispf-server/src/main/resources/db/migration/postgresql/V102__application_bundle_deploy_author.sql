-- Deploy history author. NULL on rows written before V102 means "not recorded".
-- actor_kind: human_ui | api_token | ai_agent | system | unknown.
ALTER TABLE application_bundle_deployments
    ADD COLUMN IF NOT EXISTS deployed_by VARCHAR(128);
ALTER TABLE application_bundle_deployments
    ADD COLUMN IF NOT EXISTS actor_kind VARCHAR(32);
