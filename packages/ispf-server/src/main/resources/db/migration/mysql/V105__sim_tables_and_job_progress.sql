-- Twin of postgresql/V105 (ISPF Sim Э1 tables + job progress/cancel).
-- UUID → CHAR(36), TEXT → LONGTEXT, BOOLEAN → TINYINT(1), TIMESTAMP → DATETIME(6).

ALTER TABLE platform_jobs
    ADD COLUMN progress_pct DOUBLE;

ALTER TABLE platform_jobs
    ADD COLUMN progress_message VARCHAR(512);

ALTER TABLE platform_jobs
    ADD COLUMN cancel_requested TINYINT(1) NOT NULL DEFAULT 0;

CREATE TABLE IF NOT EXISTS sim_experiments (
    experiment_id   CHAR(36)     NOT NULL PRIMARY KEY,
    model_path      VARCHAR(512) NOT NULL,
    name            VARCHAR(256) NOT NULL,
    status          VARCHAR(32)  NOT NULL,
    plan_json       LONGTEXT,
    created_at      DATETIME(6)  NOT NULL,
    created_by      VARCHAR(128),
    updated_at      DATETIME(6)
);

CREATE INDEX idx_sim_experiments_model_path ON sim_experiments (model_path);

CREATE TABLE IF NOT EXISTS sim_runs (
    run_id            CHAR(36)     NOT NULL PRIMARY KEY,
    experiment_id     CHAR(36),
    job_id            CHAR(36),
    model_path        VARCHAR(512) NOT NULL,
    model_sha256      VARCHAR(64),
    master_seed       BIGINT       NOT NULL,
    status            VARCHAR(32)  NOT NULL,
    params_json       LONGTEXT,
    kpi_json          LONGTEXT,
    entity_stats_json LONGTEXT,
    results_hash      VARCHAR(64),
    error_message     VARCHAR(4096),
    created_at        DATETIME(6)  NOT NULL,
    started_at        DATETIME(6),
    completed_at      DATETIME(6),
    created_by        VARCHAR(128)
);

CREATE INDEX idx_sim_runs_experiment ON sim_runs (experiment_id);
CREATE INDEX idx_sim_runs_job ON sim_runs (job_id);
CREATE INDEX idx_sim_runs_model_path ON sim_runs (model_path);
