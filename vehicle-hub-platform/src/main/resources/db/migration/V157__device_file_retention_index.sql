-- 附件、多媒体按保留天数清理时按发生时间查，车多时表很大，单独建时间索引
CREATE INDEX idx_vh_attachment_time ON vh_attachment (occurred_at);
CREATE INDEX idx_vh_media_file_time ON vh_media_file (occurred_at);
