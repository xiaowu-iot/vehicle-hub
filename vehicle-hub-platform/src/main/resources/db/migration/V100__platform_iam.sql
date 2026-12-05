-- 平台：组织、用户、角色、权限、登录会话、登录日志、操作审计
-- 兼容 H2（MySQL 模式）和 MySQL 8；时间列存 UTC

CREATE TABLE vh_org (
    id          BIGINT       NOT NULL PRIMARY KEY,
    name        VARCHAR(64)  NOT NULL,
    code        VARCHAR(64),
    parent_id   BIGINT,
    path        VARCHAR(512) NOT NULL,
    sort        INT          NOT NULL DEFAULT 0,
    contact     VARCHAR(32),
    phone       VARCHAR(32),
    remark      VARCHAR(255),
    created_at  TIMESTAMP(3) NOT NULL,
    updated_at  TIMESTAMP(3) NOT NULL,
    version     BIGINT       NOT NULL DEFAULT 0
);
CREATE INDEX idx_vh_org_parent ON vh_org (parent_id);
CREATE INDEX idx_vh_org_path ON vh_org (path);

CREATE TABLE vh_permission (
    id          BIGINT       NOT NULL PRIMARY KEY,
    code        VARCHAR(64)  NOT NULL,
    name        VARCHAR(64)  NOT NULL,
    module      VARCHAR(32)  NOT NULL,
    sort        INT          NOT NULL DEFAULT 0,
    created_at  TIMESTAMP(3) NOT NULL,
    updated_at  TIMESTAMP(3) NOT NULL,
    version     BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT uk_vh_permission_code UNIQUE (code)
);

CREATE TABLE vh_role (
    id          BIGINT       NOT NULL PRIMARY KEY,
    code        VARCHAR(64)  NOT NULL,
    name        VARCHAR(64)  NOT NULL,
    builtin     BOOLEAN      NOT NULL DEFAULT FALSE,
    remark      VARCHAR(255),
    created_at  TIMESTAMP(3) NOT NULL,
    updated_at  TIMESTAMP(3) NOT NULL,
    version     BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT uk_vh_role_code UNIQUE (code)
);

-- 关联表只有两列复合主键，不套 BaseEntity
CREATE TABLE vh_role_permission (
    role_id         BIGINT      NOT NULL,
    permission_code VARCHAR(64) NOT NULL,
    PRIMARY KEY (role_id, permission_code)
);

CREATE TABLE vh_user (
    id                  BIGINT       NOT NULL PRIMARY KEY,
    username            VARCHAR(64)  NOT NULL,
    password_hash       VARCHAR(100) NOT NULL,
    display_name        VARCHAR(64)  NOT NULL,
    phone               VARCHAR(32),
    email               VARCHAR(128),
    org_id              BIGINT       NOT NULL,
    super_admin         BOOLEAN      NOT NULL DEFAULT FALSE,
    enabled             BOOLEAN      NOT NULL DEFAULT TRUE,
    failed_attempts     INT          NOT NULL DEFAULT 0,
    locked_until        TIMESTAMP(3),
    last_login_at       TIMESTAMP(3),
    last_login_ip       VARCHAR(64),
    password_changed_at TIMESTAMP(3),
    remark              VARCHAR(255),
    created_at          TIMESTAMP(3) NOT NULL,
    updated_at          TIMESTAMP(3) NOT NULL,
    version             BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT uk_vh_user_username UNIQUE (username)
);
CREATE INDEX idx_vh_user_org ON vh_user (org_id);

CREATE TABLE vh_user_role (
    user_id BIGINT NOT NULL,
    role_id BIGINT NOT NULL,
    PRIMARY KEY (user_id, role_id)
);
CREATE INDEX idx_vh_user_role_role ON vh_user_role (role_id);

-- 登录会话：一次登录一条，刷新令牌只存 SHA-256；轮换时保留上一个哈希用于发现令牌被盗用
CREATE TABLE vh_auth_session (
    id              BIGINT       NOT NULL PRIMARY KEY,
    user_id         BIGINT       NOT NULL,
    refresh_hash    VARCHAR(64)  NOT NULL,
    previous_hash   VARCHAR(64),
    expires_at      TIMESTAMP(3) NOT NULL,
    revoked_at      TIMESTAMP(3),
    revoke_reason   VARCHAR(64),
    ip              VARCHAR(64),
    user_agent      VARCHAR(255),
    last_used_at    TIMESTAMP(3),
    created_at      TIMESTAMP(3) NOT NULL,
    updated_at      TIMESTAMP(3) NOT NULL,
    version         BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT uk_vh_auth_session_hash UNIQUE (refresh_hash)
);
CREATE INDEX idx_vh_auth_session_user ON vh_auth_session (user_id);
CREATE INDEX idx_vh_auth_session_prev ON vh_auth_session (previous_hash);

CREATE TABLE vh_login_log (
    id          BIGINT       NOT NULL PRIMARY KEY,
    user_id     BIGINT,
    username    VARCHAR(64),
    success     BOOLEAN      NOT NULL,
    reason      VARCHAR(128),
    ip          VARCHAR(64),
    user_agent  VARCHAR(255),
    created_at  TIMESTAMP(3) NOT NULL,
    updated_at  TIMESTAMP(3) NOT NULL,
    version     BIGINT       NOT NULL DEFAULT 0
);
CREATE INDEX idx_vh_login_log_time ON vh_login_log (created_at);
CREATE INDEX idx_vh_login_log_user ON vh_login_log (username, created_at);

CREATE TABLE vh_audit_log (
    id          BIGINT       NOT NULL PRIMARY KEY,
    user_id     BIGINT,
    username    VARCHAR(64),
    module      VARCHAR(32)  NOT NULL,
    action      VARCHAR(64)  NOT NULL,
    target      VARCHAR(255),
    success     BOOLEAN      NOT NULL,
    error       VARCHAR(500),
    duration_ms BIGINT       NOT NULL DEFAULT 0,
    ip          VARCHAR(64),
    user_agent  VARCHAR(255),
    created_at  TIMESTAMP(3) NOT NULL,
    updated_at  TIMESTAMP(3) NOT NULL,
    version     BIGINT       NOT NULL DEFAULT 0
);
CREATE INDEX idx_vh_audit_log_time ON vh_audit_log (created_at);
CREATE INDEX idx_vh_audit_log_user ON vh_audit_log (user_id, created_at);

-- ---------------- 初始数据 ----------------

INSERT INTO vh_org (id, name, code, parent_id, path, sort, created_at, updated_at, version)
VALUES (1, '默认组织', 'default', NULL, '/1/', 0, '2026-01-01 00:00:00', '2026-01-01 00:00:00', 0);

-- 全部权限点（开发规范第 6 节），新模块的权限点也在这里登记，内置管理员自动拥有
INSERT INTO vh_permission (id, code, name, module, sort, created_at, updated_at, version) VALUES
(101, 'org:view',        '查看组织',       'platform', 101, '2026-01-01 00:00:00', '2026-01-01 00:00:00', 0),
(102, 'org:manage',      '管理组织',       'platform', 102, '2026-01-01 00:00:00', '2026-01-01 00:00:00', 0),
(103, 'user:view',       '查看用户',       'platform', 103, '2026-01-01 00:00:00', '2026-01-01 00:00:00', 0),
(104, 'user:manage',     '管理用户',       'platform', 104, '2026-01-01 00:00:00', '2026-01-01 00:00:00', 0),
(105, 'role:manage',     '管理角色',       'platform', 105, '2026-01-01 00:00:00', '2026-01-01 00:00:00', 0),
(106, 'device:view',     '查看终端',       'platform', 106, '2026-01-01 00:00:00', '2026-01-01 00:00:00', 0),
(107, 'device:manage',   '管理终端',       'platform', 107, '2026-01-01 00:00:00', '2026-01-01 00:00:00', 0),
(108, 'vehicle:view',    '查看车辆',       'platform', 108, '2026-01-01 00:00:00', '2026-01-01 00:00:00', 0),
(109, 'vehicle:manage',  '管理车辆',       'platform', 109, '2026-01-01 00:00:00', '2026-01-01 00:00:00', 0),
(110, 'monitor:view',    '实时监控',       'platform', 110, '2026-01-01 00:00:00', '2026-01-01 00:00:00', 0),
(111, 'track:view',      '轨迹回放',       'platform', 111, '2026-01-01 00:00:00', '2026-01-01 00:00:00', 0),
(112, 'alarm:view',      '查看报警',       'platform', 112, '2026-01-01 00:00:00', '2026-01-01 00:00:00', 0),
(113, 'alarm:handle',    '处理报警',       'platform', 113, '2026-01-01 00:00:00', '2026-01-01 00:00:00', 0),
(114, 'rule:manage',     '管理报警规则',   'platform', 114, '2026-01-01 00:00:00', '2026-01-01 00:00:00', 0),
(115, 'fence:manage',    '管理围栏',       'platform', 115, '2026-01-01 00:00:00', '2026-01-01 00:00:00', 0),
(116, 'command:send',    '下发指令',       'platform', 116, '2026-01-01 00:00:00', '2026-01-01 00:00:00', 0),
(117, 'report:view',     '查看报表',       'platform', 117, '2026-01-01 00:00:00', '2026-01-01 00:00:00', 0),
(118, 'setting:manage',  '系统设置',       'platform', 118, '2026-01-01 00:00:00', '2026-01-01 00:00:00', 0),
(119, 'audit:view',      '查看审计日志',   'platform', 119, '2026-01-01 00:00:00', '2026-01-01 00:00:00', 0),
(120, 'openapi:manage',  '管理开放接口',   'platform', 120, '2026-01-01 00:00:00', '2026-01-01 00:00:00', 0),
(201, 'video:live',      '实时视频',       'media',    201, '2026-01-01 00:00:00', '2026-01-01 00:00:00', 0),
(202, 'video:playback',  '录像回放',       'media',    202, '2026-01-01 00:00:00', '2026-01-01 00:00:00', 0),
(203, 'video:talk',      '语音对讲',       'media',    203, '2026-01-01 00:00:00', '2026-01-01 00:00:00', 0),
(301, 'push:view',       '查看数据推送',   'integration', 301, '2026-01-01 00:00:00', '2026-01-01 00:00:00', 0),
(302, 'push:manage',     '管理数据推送',   'integration', 302, '2026-01-01 00:00:00', '2026-01-01 00:00:00', 0),
(303, 'forward:manage',  '管理 808 转发',  'integration', 303, '2026-01-01 00:00:00', '2026-01-01 00:00:00', 0),
(304, 'jt809:view',      '查看 809 链路',  'integration', 304, '2026-01-01 00:00:00', '2026-01-01 00:00:00', 0),
(305, 'jt809:manage',    '管理 809 链路',  'integration', 305, '2026-01-01 00:00:00', '2026-01-01 00:00:00', 0),
(401, 'ai:use',          '使用 AI 助手',   'ai',       401, '2026-01-01 00:00:00', '2026-01-01 00:00:00', 0),
(402, 'ai:manage',       '管理模型接入',   'ai',       402, '2026-01-01 00:00:00', '2026-01-01 00:00:00', 0),
(403, 'agent:manage',    '管理 Agent',     'ai',       403, '2026-01-01 00:00:00', '2026-01-01 00:00:00', 0);

INSERT INTO vh_role (id, code, name, builtin, remark, created_at, updated_at, version) VALUES
(1, 'admin',   '管理员', TRUE, '拥有全部权限',           '2026-01-01 00:00:00', '2026-01-01 00:00:00', 0),
(2, 'monitor', '监控员', TRUE, '只读：监控、轨迹、报警、视频', '2026-01-01 00:00:00', '2026-01-01 00:00:00', 0);

INSERT INTO vh_role_permission (role_id, permission_code) SELECT 1, code FROM vh_permission;

INSERT INTO vh_role_permission (role_id, permission_code) VALUES
(2, 'org:view'), (2, 'device:view'), (2, 'vehicle:view'), (2, 'monitor:view'), (2, 'track:view'),
(2, 'alarm:view'), (2, 'report:view'), (2, 'video:live'), (2, 'video:playback'), (2, 'push:view'), (2, 'jt809:view');
