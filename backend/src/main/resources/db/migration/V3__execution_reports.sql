CREATE TABLE scenario_run (id BIGINT AUTO_INCREMENT PRIMARY KEY,run_id BIGINT,scenario_version_id BIGINT,name VARCHAR(255),status VARCHAR(255),error_summary VARCHAR(255),UNIQUE(run_id,scenario_version_id));
CREATE TABLE step_run (id BIGINT AUTO_INCREMENT PRIMARY KEY,scenario_run_id BIGINT,step_key VARCHAR(255) UNIQUE,parent_key VARCHAR(255),step_id VARCHAR(255),iteration INT NOT NULL,status VARCHAR(255),duration_ms BIGINT,detail LONGTEXT);
CREATE INDEX ix_step_scenario ON step_run(scenario_run_id,id);
CREATE TABLE execution_payload (id BIGINT AUTO_INCREMENT PRIMARY KEY,step_run_id BIGINT UNIQUE,document LONGTEXT);
