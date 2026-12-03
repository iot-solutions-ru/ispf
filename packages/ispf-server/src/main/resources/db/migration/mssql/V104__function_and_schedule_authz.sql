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
