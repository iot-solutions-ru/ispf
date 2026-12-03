-- Add owner and explicit admin-only runAs elevation metadata for deployed application functions,
-- plus author/owner attribution for legacy platform schedules.
ALTER TABLE application_functions
    ADD COLUMN IF NOT EXISTS owner VARCHAR(255);

ALTER TABLE application_functions
    ADD COLUMN IF NOT EXISTS run_as BOOLEAN NOT NULL DEFAULT FALSE;

ALTER TABLE platform_schedules
    ADD COLUMN IF NOT EXISTS owner VARCHAR(255);
