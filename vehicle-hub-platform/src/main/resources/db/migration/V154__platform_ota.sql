-- 平台：远程升级（升级包、任务、任务明细）

CREATE TABLE vh_ota_package (
    id               BIGINT       NOT NULL PRIMARY KEY,
    name             VARCHAR(64)  NOT NULL,
    -- 0 终端 12 道路运输证 IC 卡读卡器 52 北斗卫星定位模块
    upgrade_type     INT          NOT NULL DEFAULT 0,
    maker_id         VARCHAR(16)  NOT NULL,
    firmware_version VARCHAR(64)  NOT NULL,
    file_key         VARCHAR(160) NOT NULL,
    file_name        VARCHAR(128),
    file_size        BIGINT       NOT NULL,
    sha256           VARCHAR(64)  NOT NULL,
    owner_org_id     BIGINT       NOT NULL,
    remark           VARCHAR(255),
    created_by       VARCHAR(64),
    created_at       TIMESTAMP(3) NOT NULL,
    updated_at       TIMESTAMP(3) NOT NULL,
    version          BIGINT       NOT NULL DEFAULT 0
);

CREATE TABLE vh_ota_task (
    id            BIGINT       NOT NULL PRIMARY KEY,
    name          VARCHAR(64)  NOT NULL,
    package_id    BIGINT       NOT NULL,
    status        VARCHAR(16)  NOT NULL,
    concurrency   INT          NOT NULL,
    total         INT          NOT NULL DEFAULT 0,
    succeeded     INT          NOT NULL DEFAULT 0,
    failed        INT          NOT NULL DEFAULT 0,
    owner_org_id  BIGINT       NOT NULL,
    created_by    VARCHAR(64),
    started_at    TIMESTAMP(3),
    finished_at   TIMESTAMP(3),
    created_at    TIMESTAMP(3) NOT NULL,
    updated_at    TIMESTAMP(3) NOT NULL,
    version       BIGINT       NOT NULL DEFAULT 0
);
CREATE INDEX idx_vh_ota_task_package ON vh_ota_task (package_id);

CREATE TABLE vh_ota_task_item (
    id            BIGINT       NOT NULL PRIMARY KEY,
    task_id       BIGINT       NOT NULL,
    vehicle_id    BIGINT       NOT NULL,
    terminal_id   VARCHAR(32),
    plate_no      VARCHAR(16),
    org_id        BIGINT,
    status        VARCHAR(16)  NOT NULL,
    attempts      INT          NOT NULL DEFAULT 0,
    error         VARCHAR(255),
    sent_at       TIMESTAMP(3),
    finished_at   TIMESTAMP(3),
    created_at    TIMESTAMP(3) NOT NULL,
    updated_at    TIMESTAMP(3) NOT NULL,
    version       BIGINT       NOT NULL DEFAULT 0
);
CREATE INDEX idx_vh_ota_task_item_task ON vh_ota_task_item (task_id, status);
