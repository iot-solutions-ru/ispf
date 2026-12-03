-- Twin of postgresql/V104.
ALTER TABLE application_functions ADD COLUMN owner VARCHAR(255);
ALTER TABLE application_functions ADD COLUMN run_as BOOLEAN NOT NULL DEFAULT 0;
ALTER TABLE platform_schedules ADD COLUMN owner VARCHAR(255);
