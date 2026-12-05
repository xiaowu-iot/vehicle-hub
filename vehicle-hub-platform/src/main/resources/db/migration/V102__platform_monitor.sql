-- 平台：设备影子落库、在线记录、指令记录

-- 设备影子：内存里维护，定时批量 upsert；重启后从这里恢复
CREATE TABLE vh_device_state (
    id              BIGINT       NOT NULL PRIMARY KEY,
    terminal_id     VARCHAR(32)  NOT NULL,
    device_id       BIGINT,
    vehicle_id      BIGINT,
    org_id          BIGINT,
    online          BOOLEAN      NOT NULL DEFAULT FALSE,
    online_changed_at TIMESTAMP(3),
    protocol        VARCHAR(16),
    remote_address  VARCHAR(64),
    lng             DOUBLE,
    lat             DOUBLE,
    altitude        INT,
    speed           DOUBLE,
    direction       INT,
    gps_time        TIMESTAMP(3),
    located_at      TIMESTAMP(3),
    acc_on          BOOLEAN,
    alarm_flags     BIGINT,
    status_flags    BIGINT,
    mileage         DOUBLE,
    safety_alarm    TEXT,
    energy          TEXT,
    sensors         TEXT,
    driver          TEXT,
    active_at       TIMESTAMP(3),
    created_at      TIMESTAMP(3) NOT NULL,
    updated_at      TIMESTAMP(3) NOT NULL,
    version         BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT uk_vh_device_state_tid UNIQUE (terminal_id)
);

CREATE TABLE vh_online_log (
    id              BIGINT       NOT NULL PRIMARY KEY,
    terminal_id     VARCHAR(32)  NOT NULL,
    vehicle_id      BIGINT,
    org_id          BIGINT,
    online          BOOLEAN      NOT NULL,
    reason          VARCHAR(128),
    protocol        VARCHAR(16),
    remote_address  VARCHAR(64),
    occurred_at     TIMESTAMP(3) NOT NULL,
    created_at      TIMESTAMP(3) NOT NULL,
    updated_at      TIMESTAMP(3) NOT NULL,
    version         BIGINT       NOT NULL DEFAULT 0
);
CREATE INDEX idx_vh_online_log_tid ON vh_online_log (terminal_id, occurred_at);
CREATE INDEX idx_vh_online_log_time ON vh_online_log (occurred_at);

CREATE TABLE vh_command_record (
    id                BIGINT       NOT NULL PRIMARY KEY,
    terminal_id       VARCHAR(32)  NOT NULL,
    vehicle_id        BIGINT,
    org_id            BIGINT,
    command_type      VARCHAR(64)  NOT NULL,
    command_name      VARCHAR(64)  NOT NULL,
    payload           TEXT,
    status            VARCHAR(16)  NOT NULL,
    reply_message_id  INT,
    reply_body        TEXT,
    error             VARCHAR(255),
    async_mode        BOOLEAN      NOT NULL DEFAULT FALSE,
    operator_id       BIGINT,
    operator_name     VARCHAR(64),
    sent_at           TIMESTAMP(3) NOT NULL,
    replied_at        TIMESTAMP(3),
    created_at        TIMESTAMP(3) NOT NULL,
    updated_at        TIMESTAMP(3) NOT NULL,
    version           BIGINT       NOT NULL DEFAULT 0
);
CREATE INDEX idx_vh_command_record_tid ON vh_command_record (terminal_id, sent_at);
CREATE INDEX idx_vh_command_record_time ON vh_command_record (sent_at);
