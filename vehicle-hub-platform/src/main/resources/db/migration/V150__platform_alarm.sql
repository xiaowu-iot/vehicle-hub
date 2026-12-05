-- 平台：报警记录、处置记录、报警规则、车辆限速
-- 兼容 H2（MySQL 模式）和 MySQL 8；时间列存 UTC

-- 报警记录：终端报警位、平台规则、主动安全、新能源报警统一落在这里。
-- 报警引擎用 JDBC 批量写（插入 / 更新进度 / 结束），处置只改 handle_* 列，两边互不覆盖
CREATE TABLE vh_alarm (
    id               BIGINT       NOT NULL PRIMARY KEY,
    terminal_id      VARCHAR(32)  NOT NULL,
    vehicle_id       BIGINT,
    org_id           BIGINT,
    plate_no         VARCHAR(16),
    source           VARCHAR(16)  NOT NULL,
    alarm_type       VARCHAR(48)  NOT NULL,
    type_name        VARCHAR(64)  NOT NULL,
    alarm_level      INT          NOT NULL,
    -- 去重键：同一终端同一键未结束时只更新不新增（如 T:1、P:OVERSPEED、P:FENCE_ENTER:围栏ID）
    state_key        VARCHAR(96)  NOT NULL,
    rule_id          BIGINT,
    fence_id         BIGINT,
    -- 主动安全报警标识号（十六进制），用来关联附件
    alarm_key        VARCHAR(128),
    started_at       TIMESTAMP(3) NOT NULL,
    ended_at         TIMESTAMP(3),
    duration_seconds BIGINT       NOT NULL DEFAULT 0,
    start_lng        DOUBLE,
    start_lat        DOUBLE,
    start_speed      DOUBLE,
    last_lng         DOUBLE,
    last_lat         DOUBLE,
    last_speed       DOUBLE,
    last_at          TIMESTAMP(3),
    max_speed        DOUBLE,
    hits             INT          NOT NULL DEFAULT 1,
    detail           VARCHAR(512),
    handle_status    VARCHAR(16)  NOT NULL DEFAULT 'UNHANDLED',
    handled_at       TIMESTAMP(3),
    handled_by       VARCHAR(64),
    handle_remark    VARCHAR(512),
    created_at       TIMESTAMP(3) NOT NULL,
    updated_at       TIMESTAMP(3) NOT NULL,
    version          BIGINT       NOT NULL DEFAULT 0
);
CREATE INDEX idx_vh_alarm_time ON vh_alarm (started_at);
CREATE INDEX idx_vh_alarm_vehicle ON vh_alarm (vehicle_id, started_at);
CREATE INDEX idx_vh_alarm_tid ON vh_alarm (terminal_id, started_at);
CREATE INDEX idx_vh_alarm_org ON vh_alarm (org_id, started_at);
CREATE INDEX idx_vh_alarm_open ON vh_alarm (ended_at);
CREATE INDEX idx_vh_alarm_key ON vh_alarm (alarm_key);

CREATE TABLE vh_alarm_handle (
    id               BIGINT       NOT NULL PRIMARY KEY,
    alarm_id         BIGINT       NOT NULL,
    result           VARCHAR(16)  NOT NULL,
    remark           VARCHAR(512),
    operator_id      BIGINT,
    operator_name    VARCHAR(64),
    -- 同时下发 0x8203 时的指令记录 ID / 未下发的原因
    confirm_command_id BIGINT,
    confirm_note     VARCHAR(128),
    handled_at       TIMESTAMP(3) NOT NULL,
    created_at       TIMESTAMP(3) NOT NULL,
    updated_at       TIMESTAMP(3) NOT NULL,
    version          BIGINT       NOT NULL DEFAULT 0
);
CREATE INDEX idx_vh_alarm_handle_alarm ON vh_alarm_handle (alarm_id);

-- 报警规则：参数按规则类型序列化成 JSON；生效范围为组织（含下级）和车辆，都为空时为创建者组织（含下级）
CREATE TABLE vh_alarm_rule (
    id           BIGINT       NOT NULL PRIMARY KEY,
    name         VARCHAR(64)  NOT NULL,
    rule_type    VARCHAR(32)  NOT NULL,
    params       TEXT         NOT NULL,
    org_ids      TEXT,
    vehicle_ids  TEXT,
    schedule     TEXT,
    alarm_level  INT          NOT NULL DEFAULT 0,
    enabled      BOOLEAN      NOT NULL DEFAULT TRUE,
    owner_org_id BIGINT       NOT NULL,
    remark       VARCHAR(255),
    created_by   VARCHAR(64),
    created_at   TIMESTAMP(3) NOT NULL,
    updated_at   TIMESTAMP(3) NOT NULL,
    version      BIGINT       NOT NULL DEFAULT 0
);
CREATE INDEX idx_vh_alarm_rule_owner ON vh_alarm_rule (owner_org_id);

-- 车辆自己的限速（超速规则可选「优先用车辆限速」）
CREATE TABLE vh_vehicle_speed_limit (
    id           BIGINT       NOT NULL PRIMARY KEY,
    vehicle_id   BIGINT       NOT NULL,
    speed_limit  INT          NOT NULL,
    created_at   TIMESTAMP(3) NOT NULL,
    updated_at   TIMESTAMP(3) NOT NULL,
    version      BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT uk_vh_vehicle_speed_limit UNIQUE (vehicle_id)
);
