-- 全部桌面改由统一入口按路径访问，不再各自占用宿主机端口。
-- 现有容器继续使用原来的端口，直到下一次重建；地址从容器读取，不依赖这里的记录。
ALTER TABLE desktop_instance DROP COLUMN http_port, DROP COLUMN https_port;
COMMENT ON COLUMN desktop_instance.lan_access IS '是否允许其他设备通过统一入口打开，否则只能在本机打开';
COMMENT ON COLUMN desktop_instance.allowed_origins IS '允许的网页来源，为空表示只接受同一地址打开的网页';

DELETE FROM sys_config WHERE config_key = 'desktop.port.start';
