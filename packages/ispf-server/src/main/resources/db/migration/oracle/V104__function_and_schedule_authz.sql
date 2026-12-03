-- Twin of postgresql/V104.
ALTER TABLE application_functions ADD (owner VARCHAR2(255 CHAR));
ALTER TABLE application_functions ADD (run_as NUMBER(1) DEFAULT 0 NOT NULL CHECK (run_as IN (0, 1)));
ALTER TABLE platform_schedules ADD (owner VARCHAR2(255 CHAR));
