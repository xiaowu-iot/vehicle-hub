-- 平台监控权限，内置管理员拥有
INSERT INTO vh_permission (id, code, name, module, sort, created_at, updated_at, version) VALUES
(130, 'ops:view', '平台监控', 'platform', 130, '2026-12-05 00:00:00', '2026-12-05 00:00:00', 0);

INSERT INTO vh_role_permission (role_id, permission_code) VALUES (1, 'ops:view');
