-- Twin of postgresql/V105 (ISPF Sim Э1 tables + job progress/cancel).
-- UUID → VARCHAR2(36 CHAR), TEXT → CLOB, BOOLEAN → NUMBER(1), TIMESTAMP → TIMESTAMP(6),
-- DOUBLE PRECISION → BINARY_DOUBLE, BIGINT → NUMBER(19).

ALTER TABLE platform_jobs ADD (progress_pct BINARY_DOUBLE);
ALTER TABLE platform_jobs ADD (progress_message VARCHAR2(512 CHAR));
ALTER TABLE platform_jobs ADD (cancel_requested NUMBER(1) DEFAULT 0 NOT NULL CHECK (cancel_requested IN (0, 1)));

CREATE TABLE sim_experiments (
    experiment_id   VARCHAR2(36 CHAR)  NOT NULL PRIMARY KEY,
    model_path      VARCHAR2(512 CHAR) NOT NULL,
    name            VARCHAR2(256 CHAR) NOT NULL,
    status          VARCHAR2(32 CHAR)  NOT NULL,
    plan_json       CLOB,
    created_at      TIMESTAMP(6)       NOT NULL,
    created_by      VARCHAR2(128 CHAR),
    updated_at      TIMESTAMP(6)
);

CREATE INDEX idx_sim_experiments_model_path ON sim_experiments (model_path);

CREATE TABLE sim_runs (
    run_id            VARCHAR2(36 CHAR)  NOT NULL PRIMARY KEY,
    experiment_id     VARCHAR2(36 CHAR),
    job_id            VARCHAR2(36 CHAR),
    model_path        VARCHAR2(512 CHAR) NOT NULL,
    model_sha256      VARCHAR2(64 CHAR),
    master_seed       NUMBER(19)         NOT NULL,
    status            VARCHAR2(32 CHAR)  NOT NULL,
    params_json       CLOB,
    kpi_json          CLOB,
    entity_stats_json CLOB,
    results_hash      VARCHAR2(64 CHAR),
    error_message     VARCHAR2(4096 CHAR),
    created_at        TIMESTAMP(6)       NOT NULL,
    started_at        TIMESTAMP(6),
    completed_at      TIMESTAMP(6),
    created_by        VARCHAR2(128 CHAR)
);

CREATE INDEX idx_sim_runs_experiment ON sim_runs (experiment_id);
CREATE INDEX idx_sim_runs_job ON sim_runs (job_id);
CREATE INDEX idx_sim_runs_model_path ON sim_runs (model_path);
