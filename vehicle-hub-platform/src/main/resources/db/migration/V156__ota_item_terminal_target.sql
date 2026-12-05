-- 升级任务可以直接按终端号建（没绑车的终端也能升级），明细的车辆 ID 允许为空。
-- 改的是 V154 建的表，版本号要排在它后面（全新库按版本顺序执行）。
ALTER TABLE vh_ota_task_item MODIFY COLUMN vehicle_id BIGINT NULL;
-- 终端运维面板按终端查升级记录、0x0108 升级结果按终端对明细
CREATE INDEX idx_vh_ota_task_item_terminal ON vh_ota_task_item (terminal_id);
