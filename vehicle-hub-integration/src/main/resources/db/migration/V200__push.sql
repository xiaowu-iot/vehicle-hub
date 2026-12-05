-- 数据推送中心：目标、订阅、outbox（含死信）、分钟统计

CREATE TABLE vh_push_target (
    id           BIGINT       NOT NULL PRIMARY KEY,
    name         VARCHAR(64)  NOT NULL,
    type         VARCHAR(16)  NOT NULL,
    -- 目标配置 JSON，密码 / 密钥字段已加密
    config       TEXT         NOT NULL,
    enabled      BOOLEAN      NOT NULL DEFAULT TRUE,
    -- 每秒最多投递几条，0 不限
    rate_limit   INT          NOT NULL DEFAULT 0,
    max_attempts INT          NOT NULL DEFAULT 10,
    remark       VARCHAR(255),
    created_at   TIMESTAMP(3) NOT NULL,
    updated_at   TIMESTAMP(3) NOT NULL,
    version      BIGINT       NOT NULL
);
CREATE UNIQUE INDEX uk_push_target_name ON vh_push_target (name);

CREATE TABLE vh_push_subscription (
    id                   BIGINT       NOT NULL PRIMARY KEY,
    name                 VARCHAR(64)  NOT NULL,
    target_id            BIGINT       NOT NULL,
    -- 事件类型编码，逗号分隔
    event_types          VARCHAR(512) NOT NULL,
    scope_type           VARCHAR(16)  NOT NULL,
    scope_ids            TEXT,
    include_unregistered BOOLEAN      NOT NULL DEFAULT FALSE,
    -- 过滤条件 JSON 数组
    filters              TEXT,
    -- 字段模板 JSON，空表示标准报文
    template             TEXT,
    enabled              BOOLEAN      NOT NULL DEFAULT TRUE,
    remark               VARCHAR(255),
    created_at           TIMESTAMP(3) NOT NULL,
    updated_at           TIMESTAMP(3) NOT NULL,
    version              BIGINT       NOT NULL
);
CREATE INDEX idx_push_sub_target ON vh_push_subscription (target_id);

-- 投递不出去的消息：status = PENDING 等待重发，DEAD 为死信。id 就是消息 ID，重发时不变，接收方据此幂等
CREATE TABLE vh_push_outbox (
    id              BIGINT       NOT NULL PRIMARY KEY,
    target_id       BIGINT       NOT NULL,
    subscription_id BIGINT,
    event_type      VARCHAR(32)  NOT NULL,
    terminal_id     VARCHAR(64)  NOT NULL,
    vehicle_id      BIGINT,
    occurred_at     TIMESTAMP(3) NOT NULL,
    payload         TEXT         NOT NULL,
    status          VARCHAR(8)   NOT NULL,
    attempts        INT          NOT NULL DEFAULT 0,
    next_attempt_at TIMESTAMP(3) NOT NULL,
    -- 被某个节点取走后的占用期限，过期未完成的会被重新取走
    lease_until     TIMESTAMP(3),
    last_error      VARCHAR(512),
    created_at      TIMESTAMP(3) NOT NULL,
    updated_at      TIMESTAMP(3) NOT NULL,
    version         BIGINT       NOT NULL DEFAULT 0
);
CREATE INDEX idx_push_outbox_due ON vh_push_outbox (target_id, status, next_attempt_at);
CREATE INDEX idx_push_outbox_status ON vh_push_outbox (status, created_at);

CREATE TABLE vh_push_stat_minute (
    id             BIGINT       NOT NULL PRIMARY KEY,
    target_id      BIGINT       NOT NULL,
    minute_at      TIMESTAMP(3) NOT NULL,
    success        BIGINT       NOT NULL DEFAULT 0,
    failure        BIGINT       NOT NULL DEFAULT 0,
    dead           BIGINT       NOT NULL DEFAULT 0,
    spilled        BIGINT       NOT NULL DEFAULT 0,
    latency_ms_sum BIGINT       NOT NULL DEFAULT 0,
    latency_count  BIGINT       NOT NULL DEFAULT 0,
    max_backlog    INT          NOT NULL DEFAULT 0,
    created_at     TIMESTAMP(3) NOT NULL,
    updated_at     TIMESTAMP(3) NOT NULL,
    version        BIGINT       NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_push_stat_minute ON vh_push_stat_minute (target_id, minute_at);
CREATE INDEX idx_push_stat_minute_at ON vh_push_stat_minute (minute_at);
