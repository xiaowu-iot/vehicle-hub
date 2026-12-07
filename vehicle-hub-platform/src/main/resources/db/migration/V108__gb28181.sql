-- GB/T 28181：国标设备（注册上来的 NVR、IPC、车载云台）和它目录里的通道。通道可以绑车辆，作为车辆的额外视频通道

CREATE TABLE vh_gb_device (
    id              BIGINT       NOT NULL PRIMARY KEY,
    device_id       VARCHAR(32)  NOT NULL,
    name            VARCHAR(128),
    -- 注册密码：摘要认证要用原文；为空表示用「国标接入」里的默认密码
    password        VARCHAR(64),
    status          VARCHAR(16)  NOT NULL,
    org_id          BIGINT       NOT NULL,
    manufacturer    VARCHAR(64),
    model           VARCHAR(64),
    firmware        VARCHAR(64),
    transport       VARCHAR(8),
    gb_version      VARCHAR(8),
    remote_address  VARCHAR(64),
    user_agent      VARCHAR(128),
    channel_count   INT          NOT NULL DEFAULT 0,
    registered_at   TIMESTAMP(3),
    last_online_at  TIMESTAMP(3),
    last_offline_at TIMESTAMP(3),
    remark          VARCHAR(255),
    created_at      TIMESTAMP(3) NOT NULL,
    updated_at      TIMESTAMP(3) NOT NULL,
    version         BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT uk_vh_gb_device UNIQUE (device_id)
);
CREATE INDEX idx_vh_gb_device_org ON vh_gb_device (org_id);

CREATE TABLE vh_gb_channel (
    id           BIGINT       NOT NULL PRIMARY KEY,
    device_id    VARCHAR(32)  NOT NULL,
    channel_id   VARCHAR(32)  NOT NULL,
    name         VARCHAR(128),
    manufacturer VARCHAR(64),
    model        VARCHAR(64),
    parent_id    VARCHAR(32),
    civil_code   VARCHAR(32),
    address      VARCHAR(255),
    status_on    BOOLEAN      NOT NULL DEFAULT FALSE,
    ptz_type     INT,
    longitude    DOUBLE,
    latitude     DOUBLE,
    type_code    VARCHAR(8),
    vehicle_id   BIGINT,
    -- 目录项的全部原始字段（JSON），两版标准字段有增减，平台不认识的也保留
    extra        TEXT,
    created_at   TIMESTAMP(3) NOT NULL,
    updated_at   TIMESTAMP(3) NOT NULL,
    version      BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT uk_vh_gb_channel UNIQUE (device_id, channel_id)
);
CREATE INDEX idx_vh_gb_channel_vehicle ON vh_gb_channel (vehicle_id);
