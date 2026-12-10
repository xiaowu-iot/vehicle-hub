-- 视频通道列表：逻辑通道号可以不连续（如 1,2,3,5），带云台的标 :ptz（如 5:ptz）。
-- 为空时沿用 video_channels（按 1~N 处理）
ALTER TABLE vh_terminal ADD COLUMN video_channel_list VARCHAR(1024);
ALTER TABLE vh_terminal_model ADD COLUMN video_channel_list VARCHAR(1024);
