-- 终端的主动安全地方标准（SU 苏标、GD 粤标……），为空按终端型号或自动识别
ALTER TABLE vh_terminal ADD COLUMN safety_dialect VARCHAR(16);
