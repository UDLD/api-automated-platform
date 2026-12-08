-- User authorized resetting historical test cases, environments, jobs and execution records.
-- Projects, API definitions, accounts, memberships and audit logs are preserved.
DELETE FROM execution_payload;
DELETE FROM step_run;
DELETE FROM scenario_run;
DELETE FROM job_run;
DELETE FROM inspection_job;
DELETE FROM schedule_gap;
DELETE FROM definition WHERE kind IN ('ENVIRONMENT','SCENARIO','SCENARIO_VERSION','API_VERSION');
ALTER TABLE definition ADD COLUMN environment_code VARCHAR(255);
CREATE UNIQUE INDEX ux_project_environment ON definition(project_id,kind,environment_code);
ALTER TABLE inspection_job ADD COLUMN environment_code VARCHAR(255);
ALTER TABLE job_run ADD COLUMN environment_code VARCHAR(255);
