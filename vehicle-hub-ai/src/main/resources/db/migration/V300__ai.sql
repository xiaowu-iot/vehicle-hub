-- AI 与 Agent 模块（V300 ~ V399）。兼容 H2（MySQL 模式）和 MySQL 8。

-- 模型档案：对话、看图各选一个。api_key 加密存库，接口只写不读
CREATE TABLE vh_ai_model (
    id              BIGINT       NOT NULL PRIMARY KEY,
    name            VARCHAR(64)  NOT NULL,
    protocol        VARCHAR(16)  NOT NULL,
    base_url        VARCHAR(255),
    api_key         VARCHAR(1024),
    model           VARCHAR(128) NOT NULL,
    temperature     DOUBLE,
    timeout_seconds INT          NOT NULL,
    max_tokens      INT          NOT NULL,
    use_for_chat    BOOLEAN      NOT NULL DEFAULT FALSE,
    use_for_vision  BOOLEAN      NOT NULL DEFAULT FALSE,
    enabled         BOOLEAN      NOT NULL DEFAULT TRUE,
    remark          VARCHAR(255),
    created_at      TIMESTAMP(3) NOT NULL,
    updated_at      TIMESTAMP(3) NOT NULL,
    version         BIGINT       NOT NULL
);

-- 模型调用日志（不记 key、不记提示词全文）
CREATE TABLE vh_ai_call_log (
    id            BIGINT       NOT NULL PRIMARY KEY,
    purpose       VARCHAR(32)  NOT NULL,
    profile_id    BIGINT,
    protocol      VARCHAR(16),
    model         VARCHAR(128),
    user_id       BIGINT,
    streamed      BOOLEAN      NOT NULL,
    success       BOOLEAN      NOT NULL,
    duration_ms   BIGINT       NOT NULL,
    input_tokens  INT          NOT NULL,
    output_tokens INT          NOT NULL,
    error         VARCHAR(500),
    occurred_at   TIMESTAMP(3) NOT NULL,
    created_at    TIMESTAMP(3) NOT NULL,
    updated_at    TIMESTAMP(3) NOT NULL,
    version       BIGINT       NOT NULL
);
CREATE INDEX idx_vh_ai_call_log_time ON vh_ai_call_log (occurred_at);

-- 工具调用日志（Agent、MCP、巡检）
CREATE TABLE vh_ai_tool_log (
    id              BIGINT        NOT NULL PRIMARY KEY,
    source          VARCHAR(16)   NOT NULL,
    conversation_id BIGINT,
    user_id         BIGINT,
    username        VARCHAR(64),
    tool            VARCHAR(64)   NOT NULL,
    arguments       VARCHAR(2000),
    outcome         VARCHAR(16)   NOT NULL,
    summary         VARCHAR(500),
    duration_ms     BIGINT        NOT NULL,
    occurred_at     TIMESTAMP(3)  NOT NULL,
    created_at      TIMESTAMP(3)  NOT NULL,
    updated_at      TIMESTAMP(3)  NOT NULL,
    version         BIGINT        NOT NULL
);
CREATE INDEX idx_vh_ai_tool_log_time ON vh_ai_tool_log (occurred_at);

-- Agent 会话与消息
CREATE TABLE vh_ai_conversation (
    id             BIGINT       NOT NULL PRIMARY KEY,
    user_id        BIGINT       NOT NULL,
    title          VARCHAR(128) NOT NULL,
    message_count  INT          NOT NULL,
    input_tokens   BIGINT       NOT NULL,
    output_tokens  BIGINT       NOT NULL,
    last_active_at TIMESTAMP(3) NOT NULL,
    created_at     TIMESTAMP(3) NOT NULL,
    updated_at     TIMESTAMP(3) NOT NULL,
    version        BIGINT       NOT NULL
);
CREATE INDEX idx_vh_ai_conversation_user ON vh_ai_conversation (user_id, last_active_at);

CREATE TABLE vh_ai_message (
    id              BIGINT       NOT NULL PRIMARY KEY,
    conversation_id BIGINT       NOT NULL,
    seq             INT          NOT NULL,
    role            VARCHAR(16)  NOT NULL,
    content         TEXT,
    context_note    VARCHAR(255),
    tool_calls      TEXT,
    tool_call_id    VARCHAR(128),
    tool_name       VARCHAR(64),
    is_error        BOOLEAN      NOT NULL DEFAULT FALSE,
    native_protocol VARCHAR(16),
    native_content  TEXT,
    action_id       BIGINT,
    created_at      TIMESTAMP(3) NOT NULL,
    updated_at      TIMESTAMP(3) NOT NULL,
    version         BIGINT       NOT NULL
);
CREATE INDEX idx_vh_ai_message_conv ON vh_ai_message (conversation_id, seq);

-- 待确认动作：写操作一律先落这里，人确认后才执行
CREATE TABLE vh_ai_pending_action (
    id              BIGINT       NOT NULL PRIMARY KEY,
    tool            VARCHAR(64)  NOT NULL,
    title           VARCHAR(255) NOT NULL,
    detail          TEXT,
    payload         TEXT         NOT NULL,
    permission      VARCHAR(64)  NOT NULL,
    status          VARCHAR(16)  NOT NULL,
    source          VARCHAR(16)  NOT NULL,
    user_id         BIGINT,
    username        VARCHAR(64),
    conversation_id BIGINT,
    ref_key         VARCHAR(128),
    expires_at      TIMESTAMP(3) NOT NULL,
    decided_by      VARCHAR(64),
    decided_at      TIMESTAMP(3),
    success         BOOLEAN,
    result          TEXT,
    created_at      TIMESTAMP(3) NOT NULL,
    updated_at      TIMESTAMP(3) NOT NULL,
    version         BIGINT       NOT NULL
);
CREATE INDEX idx_vh_ai_action_status ON vh_ai_pending_action (status, expires_at);
CREATE INDEX idx_vh_ai_action_ref ON vh_ai_pending_action (ref_key);
CREATE INDEX idx_vh_ai_action_user ON vh_ai_pending_action (user_id);

-- 主动安全报警复核结果（只标记，不改报警记录）
CREATE TABLE vh_ai_alarm_review (
    id              BIGINT        NOT NULL PRIMARY KEY,
    alarm_key       VARCHAR(128)  NOT NULL,
    alarm_no        VARCHAR(64),
    safety_alarm_id BIGINT,
    terminal_id     VARCHAR(32)   NOT NULL,
    vehicle_id      BIGINT,
    org_id          BIGINT,
    plate_no        VARCHAR(32),
    category        VARCHAR(16),
    type_name       VARCHAR(64),
    alarm_level     INT           NOT NULL,
    image_count     INT           NOT NULL,
    status          VARCHAR(16)   NOT NULL,
    verdict         VARCHAR(16),
    confidence      DOUBLE,
    reason          VARCHAR(1000),
    model           VARCHAR(128),
    error           VARCHAR(500),
    auto_marked     BOOLEAN       NOT NULL DEFAULT FALSE,
    occurred_at     TIMESTAMP(3),
    reviewed_at     TIMESTAMP(3)  NOT NULL,
    created_at      TIMESTAMP(3)  NOT NULL,
    updated_at      TIMESTAMP(3)  NOT NULL,
    version         BIGINT        NOT NULL
);
CREATE UNIQUE INDEX uk_vh_ai_alarm_review_key ON vh_ai_alarm_review (alarm_key);
CREATE INDEX idx_vh_ai_alarm_review_time ON vh_ai_alarm_review (reviewed_at);

-- 平台报警按天聚合（来自总线上的 AlarmRaised / AlarmHandled，供日报用）
CREATE TABLE vh_ai_alarm_daily (
    id          BIGINT       NOT NULL PRIMARY KEY,
    stat_day    VARCHAR(10)  NOT NULL,
    source      VARCHAR(16)  NOT NULL,
    alarm_type  VARCHAR(64)  NOT NULL,
    type_name   VARCHAR(64),
    alarm_level INT          NOT NULL,
    org_id      BIGINT       NOT NULL,
    raised      INT          NOT NULL,
    handled     INT          NOT NULL,
    created_at  TIMESTAMP(3) NOT NULL,
    updated_at  TIMESTAMP(3) NOT NULL,
    version     BIGINT       NOT NULL
);
CREATE UNIQUE INDEX uk_vh_ai_alarm_daily ON vh_ai_alarm_daily (stat_day, source, alarm_type, alarm_level, org_id);

-- 安全日报
CREATE TABLE vh_ai_daily_report (
    id           BIGINT       NOT NULL PRIMARY KEY,
    report_day   VARCHAR(10)  NOT NULL,
    facts        TEXT         NOT NULL,
    content      TEXT,
    model        VARCHAR(128),
    generated_at TIMESTAMP(3) NOT NULL,
    created_at   TIMESTAMP(3) NOT NULL,
    updated_at   TIMESTAMP(3) NOT NULL,
    version      BIGINT       NOT NULL
);
CREATE UNIQUE INDEX uk_vh_ai_daily_report_day ON vh_ai_daily_report (report_day);

-- 运维值守巡检结果
CREATE TABLE vh_ai_patrol_report (
    id            BIGINT       NOT NULL PRIMARY KEY,
    started_at    TIMESTAMP(3) NOT NULL,
    finished_at   TIMESTAMP(3) NOT NULL,
    severity      VARCHAR(16)  NOT NULL,
    finding_count INT          NOT NULL,
    findings      TEXT         NOT NULL,
    metrics       TEXT,
    analysis      TEXT,
    model         VARCHAR(128),
    action_ids    VARCHAR(500),
    created_at    TIMESTAMP(3) NOT NULL,
    updated_at    TIMESTAMP(3) NOT NULL,
    version       BIGINT       NOT NULL
);
CREATE INDEX idx_vh_ai_patrol_time ON vh_ai_patrol_report (started_at);

-- MCP 访问密钥：只存哈希，明文只在创建时返回一次
CREATE TABLE vh_ai_mcp_key (
    id           BIGINT       NOT NULL PRIMARY KEY,
    name         VARCHAR(64)  NOT NULL,
    key_prefix   VARCHAR(16)  NOT NULL,
    key_hash     VARCHAR(64)  NOT NULL,
    user_id      BIGINT       NOT NULL,
    allow_write  BOOLEAN      NOT NULL DEFAULT FALSE,
    enabled      BOOLEAN      NOT NULL DEFAULT TRUE,
    expires_at   TIMESTAMP(3),
    last_used_at TIMESTAMP(3),
    created_by   VARCHAR(64),
    remark       VARCHAR(255),
    created_at   TIMESTAMP(3) NOT NULL,
    updated_at   TIMESTAMP(3) NOT NULL,
    version      BIGINT       NOT NULL
);
CREATE UNIQUE INDEX uk_vh_ai_mcp_key_hash ON vh_ai_mcp_key (key_hash);
