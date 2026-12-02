-- Twin of postgresql/V102. NULL on rows written before V102 means "not recorded".
-- actor_kind: human_ui | api_token | ai_agent | system | unknown.
ALTER TABLE application_bundle_deployments ADD (deployed_by VARCHAR2(128 CHAR));
ALTER TABLE application_bundle_deployments ADD (actor_kind VARCHAR2(32 CHAR));
