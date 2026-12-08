-- 国标级联（作为下级平台接入上级国标平台）权限，内置管理员拥有
INSERT INTO vh_permission (id, code, name, module, sort, created_at, updated_at, version) VALUES
(306, 'gbcascade:view',   '查看国标级联', 'integration', 306, '2026-12-08 00:00:00', '2026-12-08 00:00:00', 0),
(307, 'gbcascade:manage', '管理国标级联', 'integration', 307, '2026-12-08 00:00:00', '2026-12-08 00:00:00', 0);

INSERT INTO vh_role_permission (role_id, permission_code) VALUES (1, 'gbcascade:view'), (1, 'gbcascade:manage');
