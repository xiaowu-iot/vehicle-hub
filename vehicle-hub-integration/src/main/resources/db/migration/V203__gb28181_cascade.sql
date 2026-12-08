-- GB/T 28181 级联：本平台作为下级平台注册到上级国标平台，1078 视频通道映射成国标通道

CREATE TABLE vh_gb_cascade_upstream (
    id                    BIGINT       NOT NULL PRIMARY KEY,
    name                  VARCHAR(64)  NOT NULL,
    -- 上级 SIP 服务编码（20 位）、域（默认编码前 10 位）、地址、端口、UDP / TCP
    server_id             VARCHAR(20)  NOT NULL,
    server_domain         VARCHAR(20),
    server_host           VARCHAR(128) NOT NULL,
    server_port           INT          NOT NULL,
    transport             VARCHAR(8)   NOT NULL,
    -- 本平台在上级那里的编码（20 位）、注册密码（加密存库）
    local_id              VARCHAR(20)  NOT NULL,
    password              VARCHAR(255),
    expires               INT          NOT NULL DEFAULT 3600,
    keepalive_interval    INT          NOT NULL DEFAULT 60,
    keepalive_max_misses  INT          NOT NULL DEFAULT 3,
    -- 目录：车辆范围、结构（TREE 组织树 / FLAT 平铺）、编码前缀（10 位）、类型码、每包条数、根节点名称
    scope_type            VARCHAR(16)  NOT NULL,
    scope_ids             TEXT,
    catalog_mode          VARCHAR(8)   NOT NULL DEFAULT 'TREE',
    code_prefix           VARCHAR(10),
    group_type            VARCHAR(3)   NOT NULL DEFAULT '215',
    org_type              VARCHAR(3)   NOT NULL DEFAULT '216',
    channel_type          VARCHAR(3)   NOT NULL DEFAULT '131',
    catalog_per_packet    INT          NOT NULL DEFAULT 8,
    root_name             VARCHAR(64),
    -- 推给上级用子码流
    sub_stream            BOOLEAN      NOT NULL DEFAULT TRUE,
    enabled               BOOLEAN      NOT NULL DEFAULT TRUE,
    remark                VARCHAR(255),
    created_at            TIMESTAMP(3) NOT NULL,
    updated_at            TIMESTAMP(3) NOT NULL,
    version               BIGINT       NOT NULL
);
CREATE UNIQUE INDEX uk_gb_cascade_upstream_name ON vh_gb_cascade_upstream (name);

-- 国标编码的序号（20 位编码的最后 6 位）：第一次用到时分配，之后不变，删了的车也不回收。
-- seq 是序号空间：NODE（组织、车辆两种目录节点共用，类型码默认相同）/ CHANNEL（通道）
-- kind + ref_key：ORG 组织 ID / VEHICLE 车辆 ID / CHANNEL 车辆 ID:通道号
CREATE TABLE vh_gb_cascade_code (
    id          BIGINT       NOT NULL PRIMARY KEY,
    seq         VARCHAR(16)  NOT NULL,
    kind        VARCHAR(16)  NOT NULL,
    ref_key     VARCHAR(64)  NOT NULL,
    serial      INT          NOT NULL,
    created_at  TIMESTAMP(3) NOT NULL,
    updated_at  TIMESTAMP(3) NOT NULL,
    version     BIGINT       NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX uk_gb_cascade_code_ref ON vh_gb_cascade_code (kind, ref_key);
CREATE UNIQUE INDEX uk_gb_cascade_code_serial ON vh_gb_cascade_code (seq, serial);
