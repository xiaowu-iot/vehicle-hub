-- 808 转发（一车多平台）：上游平台、上游分配的鉴权码、终端注册信息

CREATE TABLE vh_forward_target (
    id                   BIGINT       NOT NULL PRIMARY KEY,
    name                 VARCHAR(64)  NOT NULL,
    host                 VARCHAR(128) NOT NULL,
    port                 INT          NOT NULL,
    -- FOLLOW 跟随终端，或 V2011 / V2013 / V2019
    protocol_version     VARCHAR(8)   NOT NULL,
    scope_type           VARCHAR(16)  NOT NULL,
    scope_ids            TEXT,
    include_unregistered BOOLEAN      NOT NULL DEFAULT FALSE,
    heartbeat_seconds    INT          NOT NULL DEFAULT 30,
    -- 上游断线期间每台车最多缓存几个位置
    cache_limit          INT          NOT NULL DEFAULT 2000,
    enabled              BOOLEAN      NOT NULL DEFAULT TRUE,
    remark               VARCHAR(255),
    created_at           TIMESTAMP(3) NOT NULL,
    updated_at           TIMESTAMP(3) NOT NULL,
    version              BIGINT       NOT NULL
);
CREATE UNIQUE INDEX uk_forward_target_name ON vh_forward_target (name);

CREATE TABLE vh_forward_auth (
    id          BIGINT       NOT NULL PRIMARY KEY,
    target_id   BIGINT       NOT NULL,
    terminal_id VARCHAR(32)  NOT NULL,
    auth_code   VARCHAR(128) NOT NULL,
    created_at  TIMESTAMP(3) NOT NULL,
    updated_at  TIMESTAMP(3) NOT NULL,
    version     BIGINT       NOT NULL
);
CREATE UNIQUE INDEX uk_forward_auth ON vh_forward_auth (target_id, terminal_id);

-- 终端最近一次 0x0100 注册上报的信息，代替终端向上游注册、809 上传车辆注册信息时用
CREATE TABLE vh_forward_terminal_profile (
    id               BIGINT       NOT NULL PRIMARY KEY,
    terminal_id      VARCHAR(32)  NOT NULL,
    protocol_version INT          NOT NULL,
    province_id      INT          NOT NULL,
    city_id          INT          NOT NULL,
    maker_id         VARCHAR(16),
    model            VARCHAR(32),
    device_no        VARCHAR(32),
    plate_color      INT          NOT NULL,
    plate_no         VARCHAR(32),
    created_at       TIMESTAMP(3) NOT NULL,
    updated_at       TIMESTAMP(3) NOT NULL,
    version          BIGINT       NOT NULL
);
CREATE UNIQUE INDEX uk_forward_profile ON vh_forward_terminal_profile (terminal_id);
