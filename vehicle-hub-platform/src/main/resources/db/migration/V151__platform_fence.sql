-- 平台：电子围栏（圆形 / 矩形 / 多边形 / 路线）

CREATE TABLE vh_fence (
    id               BIGINT       NOT NULL PRIMARY KEY,
    name             VARCHAR(64)  NOT NULL,
    shape            VARCHAR(16)  NOT NULL,
    -- 顶点 JSON：[[经度,纬度],...]，WGS84
    points           TEXT         NOT NULL,
    radius           DOUBLE       NOT NULL DEFAULT 0,
    -- 路线宽度（米），车辆离路线中心线超过一半宽度算偏离
    width            DOUBLE       NOT NULL DEFAULT 0,
    max_speed        INT          NOT NULL DEFAULT 0,
    org_ids          TEXT,
    vehicle_ids      TEXT,
    schedule         TEXT,
    enabled          BOOLEAN      NOT NULL DEFAULT TRUE,
    -- 下发到终端时用的区域 ID（808 里是 32 位）
    terminal_area_id BIGINT       NOT NULL,
    owner_org_id     BIGINT       NOT NULL,
    remark           VARCHAR(255),
    created_by       VARCHAR(64),
    created_at       TIMESTAMP(3) NOT NULL,
    updated_at       TIMESTAMP(3) NOT NULL,
    version          BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT uk_vh_fence_area UNIQUE (terminal_area_id)
);
CREATE INDEX idx_vh_fence_owner ON vh_fence (owner_org_id);
