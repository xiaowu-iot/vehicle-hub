-- 平台：终端上来的多媒体、报警附件、主动安全报警、新能源 / 排放数据、驾驶员插拔卡记录

CREATE TABLE vh_media_file (
    id          BIGINT       NOT NULL PRIMARY KEY,
    terminal_id VARCHAR(32)  NOT NULL,
    vehicle_id  BIGINT,
    org_id      BIGINT,
    media_id    BIGINT       NOT NULL,
    media_type  INT          NOT NULL,
    format      INT          NOT NULL,
    event_code  INT          NOT NULL,
    channel     INT          NOT NULL,
    file_key    VARCHAR(160) NOT NULL,
    lng         DOUBLE,
    lat         DOUBLE,
    occurred_at TIMESTAMP(3) NOT NULL,
    created_at  TIMESTAMP(3) NOT NULL,
    updated_at  TIMESTAMP(3) NOT NULL,
    version     BIGINT       NOT NULL DEFAULT 0
);
CREATE INDEX idx_vh_media_file_tid ON vh_media_file (terminal_id, occurred_at);
CREATE INDEX idx_vh_media_file_vehicle ON vh_media_file (vehicle_id, occurred_at);

CREATE TABLE vh_safety_alarm (
    id               BIGINT       NOT NULL PRIMARY KEY,
    terminal_id      VARCHAR(32)  NOT NULL,
    vehicle_id       BIGINT,
    org_id           BIGINT,
    category         VARCHAR(8)   NOT NULL,
    type_code        INT          NOT NULL,
    type_name        VARCHAR(64),
    alarm_level      INT          NOT NULL DEFAULT 0,
    alarm_status     INT          NOT NULL DEFAULT 0,
    alarm_id         BIGINT       NOT NULL DEFAULT 0,
    alarm_key        VARCHAR(128),
    attachment_count INT          NOT NULL DEFAULT 0,
    dialect          VARCHAR(16),
    lng              DOUBLE,
    lat              DOUBLE,
    speed            DOUBLE,
    details          TEXT,
    occurred_at      TIMESTAMP(3) NOT NULL,
    created_at       TIMESTAMP(3) NOT NULL,
    updated_at       TIMESTAMP(3) NOT NULL,
    version          BIGINT       NOT NULL DEFAULT 0
);
CREATE INDEX idx_vh_safety_alarm_tid ON vh_safety_alarm (terminal_id, occurred_at);
CREATE INDEX idx_vh_safety_alarm_vehicle ON vh_safety_alarm (vehicle_id, occurred_at);
CREATE INDEX idx_vh_safety_alarm_key ON vh_safety_alarm (alarm_key);
CREATE INDEX idx_vh_safety_alarm_time ON vh_safety_alarm (occurred_at);

CREATE TABLE vh_attachment (
    id          BIGINT       NOT NULL PRIMARY KEY,
    terminal_id VARCHAR(32)  NOT NULL,
    vehicle_id  BIGINT,
    org_id      BIGINT,
    alarm_key   VARCHAR(128),
    alarm_no    VARCHAR(64),
    file_name   VARCHAR(128) NOT NULL,
    file_key    VARCHAR(160) NOT NULL,
    file_size   BIGINT       NOT NULL DEFAULT 0,
    occurred_at TIMESTAMP(3) NOT NULL,
    created_at  TIMESTAMP(3) NOT NULL,
    updated_at  TIMESTAMP(3) NOT NULL,
    version     BIGINT       NOT NULL DEFAULT 0
);
CREATE INDEX idx_vh_attachment_key ON vh_attachment (alarm_key);
CREATE INDEX idx_vh_attachment_tid ON vh_attachment (terminal_id, occurred_at);

CREATE TABLE vh_energy_record (
    id           BIGINT       NOT NULL PRIMARY KEY,
    terminal_id  VARCHAR(32)  NOT NULL,
    vehicle_id   BIGINT,
    org_id       BIGINT,
    protocol     VARCHAR(16)  NOT NULL,
    vin          VARCHAR(32),
    command      INT          NOT NULL,
    data         TEXT,
    collected_at TIMESTAMP(3),
    occurred_at  TIMESTAMP(3) NOT NULL,
    created_at   TIMESTAMP(3) NOT NULL,
    updated_at   TIMESTAMP(3) NOT NULL,
    version      BIGINT       NOT NULL DEFAULT 0
);
CREATE INDEX idx_vh_energy_record_tid ON vh_energy_record (terminal_id, occurred_at);
CREATE INDEX idx_vh_energy_record_time ON vh_energy_record (occurred_at);

CREATE TABLE vh_driver_event (
    id             BIGINT       NOT NULL PRIMARY KEY,
    terminal_id    VARCHAR(32)  NOT NULL,
    vehicle_id     BIGINT,
    org_id         BIGINT,
    driver_id      BIGINT,
    card_state     INT          NOT NULL,
    read_result    INT          NOT NULL DEFAULT 0,
    driver_name    VARCHAR(32),
    certificate_no VARCHAR(32),
    issuer         VARCHAR(64),
    valid_until    VARCHAR(10),
    id_card_no     VARCHAR(32),
    event_time     TIMESTAMP(3),
    occurred_at    TIMESTAMP(3) NOT NULL,
    created_at     TIMESTAMP(3) NOT NULL,
    updated_at     TIMESTAMP(3) NOT NULL,
    version        BIGINT       NOT NULL DEFAULT 0
);
CREATE INDEX idx_vh_driver_event_tid ON vh_driver_event (terminal_id, occurred_at);
CREATE INDEX idx_vh_driver_event_driver ON vh_driver_event (driver_id, occurred_at);
