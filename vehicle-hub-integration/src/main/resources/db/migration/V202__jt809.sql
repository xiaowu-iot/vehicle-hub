-- JT/T 809：作为下级平台的上报链路、作为上级平台的下级平台台账、往来事件（查岗、督办、拍照……）

CREATE TABLE vh_jt809_link (
    id                 BIGINT       NOT NULL PRIMARY KEY,
    name               VARCHAR(64)  NOT NULL,
    upper_host         VARCHAR(128) NOT NULL,
    upper_port         INT          NOT NULL,
    user_id            BIGINT       NOT NULL,
    -- 口令、加密参数加密存库
    password           VARCHAR(255) NOT NULL,
    access_code        BIGINT       NOT NULL,
    -- 2011 / 2019
    standard           VARCHAR(8)   NOT NULL,
    -- 数据头里的协议版本号，如 1.2.15
    protocol_version   VARCHAR(16)  NOT NULL,
    encrypt            BOOLEAN      NOT NULL DEFAULT FALSE,
    crypto_keys        VARCHAR(255),
    down_link_ip       VARCHAR(64)  NOT NULL,
    down_link_port     INT          NOT NULL,
    down_link_bind     VARCHAR(64),
    link_test_seconds  INT          NOT NULL DEFAULT 60,
    -- 0x1201 里的平台唯一编码
    platform_id        VARCHAR(16),
    scope_type         VARCHAR(16)  NOT NULL,
    scope_ids          TEXT,
    enabled            BOOLEAN      NOT NULL DEFAULT TRUE,
    remark             VARCHAR(255),
    created_at         TIMESTAMP(3) NOT NULL,
    updated_at         TIMESTAMP(3) NOT NULL,
    version            BIGINT       NOT NULL
);
CREATE UNIQUE INDEX uk_jt809_link_name ON vh_jt809_link (name);

-- 已经向上级上传过注册信息（0x1201）的车辆
CREATE TABLE vh_jt809_registered (
    id          BIGINT       NOT NULL PRIMARY KEY,
    link_id     BIGINT       NOT NULL,
    plate_no    VARCHAR(32)  NOT NULL,
    plate_color INT          NOT NULL,
    created_at  TIMESTAMP(3) NOT NULL,
    updated_at  TIMESTAMP(3) NOT NULL,
    version     BIGINT       NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_jt809_registered ON vh_jt809_registered (link_id, plate_no, plate_color);

CREATE TABLE vh_jt809_subordinate (
    id                BIGINT       NOT NULL PRIMARY KEY,
    name              VARCHAR(64)  NOT NULL,
    access_code       BIGINT       NOT NULL,
    user_id           BIGINT       NOT NULL,
    password          VARCHAR(255) NOT NULL,
    standard          VARCHAR(8)   NOT NULL,
    protocol_version  VARCHAR(16)  NOT NULL,
    encrypt           BOOLEAN      NOT NULL DEFAULT FALSE,
    crypto_keys       VARCHAR(255),
    -- 逗号分隔的 IP 或 CIDR，空表示不限
    ip_whitelist      VARCHAR(512),
    -- 下级平台登录时报的从链路地址在内网时，用这里的地址代替
    down_link_host    VARCHAR(128),
    enabled           BOOLEAN      NOT NULL DEFAULT TRUE,
    remark            VARCHAR(255),
    created_at        TIMESTAMP(3) NOT NULL,
    updated_at        TIMESTAMP(3) NOT NULL,
    version           BIGINT       NOT NULL
);
CREATE UNIQUE INDEX uk_jt809_subordinate_code ON vh_jt809_subordinate (access_code);

-- 809 往来事件：role = LOWER 我方是下级（上级发来的查岗、督办……），UPPER 我方是上级（下级的应答、报警……）
CREATE TABLE vh_jt809_event (
    id          BIGINT       NOT NULL PRIMARY KEY,
    role        VARCHAR(8)   NOT NULL,
    link_id     BIGINT       NOT NULL,
    kind        VARCHAR(32)  NOT NULL,
    msg_type    INT          NOT NULL,
    plate_no    VARCHAR(32),
    plate_color INT,
    -- 查岗的信息 ID、督办 ID 等，应答时要原样带回
    ref_id      BIGINT,
    content     VARCHAR(1024),
    detail      TEXT,
    status      VARCHAR(16)  NOT NULL,
    deadline_at TIMESTAMP(3),
    handled_at  TIMESTAMP(3),
    handled_by  VARCHAR(64),
    answer      VARCHAR(1024),
    file_key    VARCHAR(128),
    created_at  TIMESTAMP(3) NOT NULL,
    updated_at  TIMESTAMP(3) NOT NULL,
    version     BIGINT       NOT NULL
);
CREATE INDEX idx_jt809_event_link ON vh_jt809_event (role, link_id, created_at);
CREATE INDEX idx_jt809_event_status ON vh_jt809_event (status, kind, deadline_at);
CREATE INDEX idx_jt809_event_ref ON vh_jt809_event (role, link_id, kind, ref_id);
