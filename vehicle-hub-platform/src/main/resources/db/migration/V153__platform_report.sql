-- 平台：车辆日统计（每天凌晨汇总前一天，可补算）

CREATE TABLE vh_daily_stat (
    id              BIGINT       NOT NULL PRIMARY KEY,
    -- 业务时区的日期 yyyy-MM-dd
    stat_date       VARCHAR(10)  NOT NULL,
    vehicle_id      BIGINT       NOT NULL,
    org_id          BIGINT,
    plate_no        VARCHAR(16),
    mileage_km      DOUBLE       NOT NULL DEFAULT 0,
    drive_seconds   BIGINT       NOT NULL DEFAULT 0,
    online_seconds  BIGINT       NOT NULL DEFAULT 0,
    max_speed       DOUBLE       NOT NULL DEFAULT 0,
    avg_speed       DOUBLE       NOT NULL DEFAULT 0,
    point_count     INT          NOT NULL DEFAULT 0,
    stop_count      INT          NOT NULL DEFAULT 0,
    stop_seconds    BIGINT       NOT NULL DEFAULT 0,
    alarm_count     INT          NOT NULL DEFAULT 0,
    -- 各类报警次数 JSON：{"PLATFORM_OVERSPEED":3,...}
    alarm_counts    TEXT,
    first_at        TIMESTAMP(3),
    last_at         TIMESTAMP(3),
    created_at      TIMESTAMP(3) NOT NULL,
    updated_at      TIMESTAMP(3) NOT NULL,
    version         BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT uk_vh_daily_stat UNIQUE (vehicle_id, stat_date)
);
CREATE INDEX idx_vh_daily_stat_date ON vh_daily_stat (stat_date, org_id);
