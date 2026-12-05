-- 车辆在地图上的图标（车型图形编码，如 BUS、TAXI），为空用默认图标
ALTER TABLE vh_vehicle ADD COLUMN icon VARCHAR(32);
