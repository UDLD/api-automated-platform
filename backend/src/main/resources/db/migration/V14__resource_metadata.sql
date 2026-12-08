ALTER TABLE definition ADD COLUMN created_by VARCHAR(255);
ALTER TABLE definition ADD COLUMN updated_by VARCHAR(255);
ALTER TABLE definition ADD COLUMN updated_at DATETIME(6);
ALTER TABLE inspection_job ADD COLUMN created_by VARCHAR(255);
ALTER TABLE inspection_job ADD COLUMN created_at DATETIME(6);
ALTER TABLE inspection_job ADD COLUMN updated_by VARCHAR(255);
ALTER TABLE inspection_job ADD COLUMN updated_at DATETIME(6);
