-- 平台：终端型号、传感器模板、SIM 卡、车辆、终端（含绑定）、驾驶员、待审核注册

CREATE TABLE vh_sensor_template (
    id          BIGINT       NOT NULL PRIMARY KEY,
    name        VARCHAR(64)  NOT NULL,
    fields      TEXT         NOT NULL,
    remark      VARCHAR(255),
    created_at  TIMESTAMP(3) NOT NULL,
    updated_at  TIMESTAMP(3) NOT NULL,
    version     BIGINT       NOT NULL DEFAULT 0
);

CREATE TABLE vh_terminal_model (
    id                  BIGINT       NOT NULL PRIMARY KEY,
    maker               VARCHAR(64)  NOT NULL,
    model               VARCHAR(64)  NOT NULL,
    protocol_version    VARCHAR(16),
    safety_dialect      VARCHAR(16),
    video_channels      INT          NOT NULL DEFAULT 0,
    sensor_template_id  BIGINT,
    remark              VARCHAR(255),
    created_at          TIMESTAMP(3) NOT NULL,
    updated_at          TIMESTAMP(3) NOT NULL,
    version             BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT uk_vh_terminal_model UNIQUE (maker, model)
);

CREATE TABLE vh_sim_card (
    id           BIGINT       NOT NULL PRIMARY KEY,
    iccid        VARCHAR(32)  NOT NULL,
    msisdn       VARCHAR(20),
    carrier      VARCHAR(16),
    plan_name    VARCHAR(64),
    status       VARCHAR(16)  NOT NULL,
    activated_at TIMESTAMP(3),
    expires_at   TIMESTAMP(3),
    org_id       BIGINT       NOT NULL,
    remark       VARCHAR(255),
    created_at   TIMESTAMP(3) NOT NULL,
    updated_at   TIMESTAMP(3) NOT NULL,
    version      BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT uk_vh_sim_card_iccid UNIQUE (iccid),
    CONSTRAINT uk_vh_sim_card_msisdn UNIQUE (msisdn)
);
CREATE INDEX idx_vh_sim_card_org ON vh_sim_card (org_id);

CREATE TABLE vh_vehicle (
    id           BIGINT       NOT NULL PRIMARY KEY,
    plate_no     VARCHAR(16)  NOT NULL,
    plate_color  INT          NOT NULL DEFAULT 2,
    vin          VARCHAR(32),
    vehicle_type VARCHAR(32),
    org_id       BIGINT       NOT NULL,
    remark       VARCHAR(255),
    created_at   TIMESTAMP(3) NOT NULL,
    updated_at   TIMESTAMP(3) NOT NULL,
    version      BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT uk_vh_vehicle_plate UNIQUE (plate_no, plate_color),
    CONSTRAINT uk_vh_vehicle_vin UNIQUE (vin)
);
CREATE INDEX idx_vh_vehicle_org ON vh_vehicle (org_id);

-- 终端号：808 为终端手机号，32960 / HJ 1239 为 VIN
CREATE TABLE vh_terminal (
    id               BIGINT       NOT NULL PRIMARY KEY,
    terminal_id      VARCHAR(32)  NOT NULL,
    protocol         VARCHAR(16)  NOT NULL,
    protocol_version VARCHAR(16),
    device_no        VARCHAR(32),
    maker_id         VARCHAR(32),
    imei             VARCHAR(32),
    firmware_version VARCHAR(64),
    model_id         BIGINT,
    sim_card_id      BIGINT,
    auth_code        VARCHAR(64),
    status           VARCHAR(16)  NOT NULL,
    org_id           BIGINT       NOT NULL,
    vehicle_id       BIGINT,
    primary_terminal BOOLEAN      NOT NULL DEFAULT FALSE,
    registered_at    TIMESTAMP(3),
    remark           VARCHAR(255),
    created_at       TIMESTAMP(3) NOT NULL,
    updated_at       TIMESTAMP(3) NOT NULL,
    version          BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT uk_vh_terminal_tid UNIQUE (terminal_id)
);
CREATE INDEX idx_vh_terminal_org ON vh_terminal (org_id);
CREATE INDEX idx_vh_terminal_vehicle ON vh_terminal (vehicle_id);
CREATE INDEX idx_vh_terminal_sim ON vh_terminal (sim_card_id);
CREATE INDEX idx_vh_terminal_model ON vh_terminal (model_id);

CREATE TABLE vh_driver (
    id              BIGINT       NOT NULL PRIMARY KEY,
    name            VARCHAR(32)  NOT NULL,
    phone           VARCHAR(32),
    id_card_no      VARCHAR(32),
    license_no      VARCHAR(32),
    license_class   VARCHAR(8),
    license_expiry  VARCHAR(10),
    certificate_no  VARCHAR(32),
    org_id          BIGINT       NOT NULL,
    remark          VARCHAR(255),
    created_at      TIMESTAMP(3) NOT NULL,
    updated_at      TIMESTAMP(3) NOT NULL,
    version         BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT uk_vh_driver_certificate UNIQUE (certificate_no)
);
CREATE INDEX idx_vh_driver_org ON vh_driver (org_id);

CREATE TABLE vh_pending_registration (
    id               BIGINT       NOT NULL PRIMARY KEY,
    terminal_id      VARCHAR(32)  NOT NULL,
    protocol_version VARCHAR(16),
    province_id      INT          NOT NULL DEFAULT 0,
    city_id          INT          NOT NULL DEFAULT 0,
    maker_id         VARCHAR(32),
    model            VARCHAR(64),
    device_no        VARCHAR(32),
    plate_color      INT          NOT NULL DEFAULT 0,
    plate_no         VARCHAR(32),
    remote_address   VARCHAR(64),
    attempts         INT          NOT NULL DEFAULT 1,
    last_attempt_at  TIMESTAMP(3) NOT NULL,
    status           VARCHAR(16)  NOT NULL,
    handled_by       VARCHAR(64),
    handled_at       TIMESTAMP(3),
    created_at       TIMESTAMP(3) NOT NULL,
    updated_at       TIMESTAMP(3) NOT NULL,
    version          BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT uk_vh_pending_registration UNIQUE (terminal_id)
);
