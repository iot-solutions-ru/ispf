-- Twin of postgresql/V105 (ISPF Sim Э1 tables + job progress/cancel).
IF COL_LENGTH('platform_jobs', 'progress_pct') IS NULL
    ALTER TABLE platform_jobs ADD progress_pct FLOAT;
GO
IF COL_LENGTH('platform_jobs', 'progress_message') IS NULL
    ALTER TABLE platform_jobs ADD progress_message VARCHAR(512);
GO
IF COL_LENGTH('platform_jobs', 'cancel_requested') IS NULL
    ALTER TABLE platform_jobs ADD cancel_requested BIT NOT NULL CONSTRAINT DF_platform_jobs_cancel_requested DEFAULT 0;
GO

IF OBJECT_ID(N'sim_experiments', N'U') IS NULL
BEGIN
    CREATE TABLE sim_experiments (
        experiment_id   UNIQUEIDENTIFIER NOT NULL PRIMARY KEY,
        model_path      VARCHAR(512) NOT NULL,
        name            VARCHAR(256) NOT NULL,
        status          VARCHAR(32)  NOT NULL,
        plan_json       NVARCHAR(MAX),
        created_at      DATETIME2    NOT NULL,
        created_by      VARCHAR(128),
        updated_at      DATETIME2
    );
END
GO

IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = N'idx_sim_experiments_model_path' AND object_id = OBJECT_ID(N'sim_experiments'))
    CREATE INDEX idx_sim_experiments_model_path ON sim_experiments (model_path);
GO

IF OBJECT_ID(N'sim_runs', N'U') IS NULL
BEGIN
    CREATE TABLE sim_runs (
        run_id            UNIQUEIDENTIFIER NOT NULL PRIMARY KEY,
        experiment_id     UNIQUEIDENTIFIER,
        job_id            UNIQUEIDENTIFIER,
        model_path        VARCHAR(512) NOT NULL,
        model_sha256      VARCHAR(64),
        master_seed       BIGINT       NOT NULL,
        status            VARCHAR(32)  NOT NULL,
        params_json       NVARCHAR(MAX),
        kpi_json          NVARCHAR(MAX),
        entity_stats_json NVARCHAR(MAX),
        results_hash      VARCHAR(64),
        error_message     VARCHAR(4096),
        created_at        DATETIME2    NOT NULL,
        started_at        DATETIME2,
        completed_at      DATETIME2,
        created_by        VARCHAR(128)
    );
END
GO

IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = N'idx_sim_runs_experiment' AND object_id = OBJECT_ID(N'sim_runs'))
    CREATE INDEX idx_sim_runs_experiment ON sim_runs (experiment_id);
GO
IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = N'idx_sim_runs_job' AND object_id = OBJECT_ID(N'sim_runs'))
    CREATE INDEX idx_sim_runs_job ON sim_runs (job_id);
GO
IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = N'idx_sim_runs_model_path' AND object_id = OBJECT_ID(N'sim_runs'))
    CREATE INDEX idx_sim_runs_model_path ON sim_runs (model_path);
GO
