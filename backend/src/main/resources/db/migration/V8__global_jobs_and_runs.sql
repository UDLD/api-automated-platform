ALTER TABLE inspection_job ADD COLUMN scenario_environments_json LONGTEXT;
ALTER TABLE job_run ADD COLUMN owner_username VARCHAR(255);
CREATE UNIQUE INDEX ux_job_run_idempotency ON job_run(job_id,idempotency_key);
CREATE INDEX ix_run_owner_created ON job_run(owner_username,created_at,id);
