ALTER TABLE platform_account ADD COLUMN role VARCHAR(32) NOT NULL DEFAULT 'VIEWER';
ALTER TABLE platform_account ADD COLUMN enabled BOOLEAN NOT NULL DEFAULT TRUE;
ALTER TABLE platform_account ADD COLUMN version BIGINT NOT NULL DEFAULT 0;
UPDATE platform_account a SET role=CASE
 WHEN EXISTS(SELECT 1 FROM project_member m WHERE m.username=a.username AND m.role='ADMIN') THEN 'PROJECT_ADMIN'
 WHEN EXISTS(SELECT 1 FROM project_member m WHERE m.username=a.username AND m.role='EDITOR') THEN 'EDITOR'
 ELSE 'VIEWER' END;
DROP TABLE project_member;
