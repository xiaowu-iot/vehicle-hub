-- 平台：开放接口令牌。令牌明文只在创建时返回一次，库里只存 SHA-256

CREATE TABLE vh_open_token (
    id            BIGINT        NOT NULL PRIMARY KEY,
    name          VARCHAR(64)   NOT NULL,
    token_hash    VARCHAR(64)   NOT NULL,
    -- 明文前几位，列表里用来辨认是哪个令牌
    token_prefix  VARCHAR(16)   NOT NULL,
    -- 可见数据的组织（含下级），空表示全部（只有超级管理员能建）
    org_id        BIGINT,
    scope         VARCHAR(16)   NOT NULL,
    expires_at    TIMESTAMP(3),
    ip_whitelist  VARCHAR(1024),
    rate_limit    INT           NOT NULL DEFAULT 600,
    enabled       BOOLEAN       NOT NULL DEFAULT TRUE,
    last_used_at  TIMESTAMP(3),
    last_used_ip  VARCHAR(64),
    created_by    VARCHAR(64),
    remark        VARCHAR(255),
    created_at    TIMESTAMP(3)  NOT NULL,
    updated_at    TIMESTAMP(3)  NOT NULL,
    version       BIGINT        NOT NULL DEFAULT 0,
    CONSTRAINT uk_vh_open_token_hash UNIQUE (token_hash)
);
