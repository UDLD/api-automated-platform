ALTER TABLE inspection_job ADD COLUMN params_json LONGTEXT;
UPDATE inspection_job SET params_json='{}' WHERE params_json IS NULL;
