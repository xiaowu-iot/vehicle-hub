-- 平台：系统设置（页面上可以改的项）。键的含义见 SettingKey

CREATE TABLE vh_setting (
    id            BIGINT       NOT NULL PRIMARY KEY,
    setting_key   VARCHAR(64)  NOT NULL,
    setting_value TEXT,
    created_at    TIMESTAMP(3) NOT NULL,
    updated_at    TIMESTAMP(3) NOT NULL,
    version       BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT uk_vh_setting_key UNIQUE (setting_key)
);
