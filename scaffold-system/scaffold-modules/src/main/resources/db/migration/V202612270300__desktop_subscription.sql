-- 上网方式增加「订阅」：每台桌面另有一个 mihomo 容器下载订阅、测速和连接节点，网关的流量都转发给它。
ALTER TABLE desktop_instance ALTER COLUMN proxy_type TYPE VARCHAR(20);
ALTER TABLE desktop_instance ADD COLUMN subscription_url VARCHAR(2048), ADD COLUMN proxy_node VARCHAR(255);
COMMENT ON COLUMN desktop_instance.proxy_type IS '上网方式：socks5、http、subscription（订阅）、direct（直连）';
COMMENT ON COLUMN desktop_instance.subscription_url IS '订阅链接。拿到它就能使用整个订阅，不能返回给前端';
COMMENT ON COLUMN desktop_instance.proxy_node IS '使用订阅里的哪个节点，为空表示自动选择延迟最低的；改动立即生效，不需要重启桌面';

INSERT INTO sys_config (config_name, config_key, config_value, config_type, builtin, remark, create_by, update_by)
VALUES ('远程桌面-订阅代理镜像', 'desktop.image.proxy', 'metacubex/mihomo@sha256:7f176a7a6d3f7b6a96aef3c3c811962c58e95e2508f30f6d5fc4a1d9f5936c40', 'Y', 1, '使用订阅上网的桌面用它连接节点，本机没有时自动拉取', 'system', 'system')
ON CONFLICT DO NOTHING;
