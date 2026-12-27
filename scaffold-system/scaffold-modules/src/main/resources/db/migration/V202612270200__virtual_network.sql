-- 虚拟网络：用 ZeroTier 让自己的设备在任何地方都能连接桌面。网络和设备由 ZeroTier 控制器保存，这里只记录每台桌面加入了哪个。
ALTER TABLE desktop_instance
    ADD COLUMN network_id VARCHAR(16),
    ADD COLUMN network_ip VARCHAR(15),
    ADD COLUMN network_member VARCHAR(10),
    ADD COLUMN network_identity VARCHAR(500);
COMMENT ON COLUMN desktop_instance.network_id IS '加入的虚拟网络，为空表示没有加入';
COMMENT ON COLUMN desktop_instance.network_ip IS '在虚拟网络里的固定地址';
COMMENT ON COLUMN desktop_instance.network_member IS '在虚拟网络里的设备 ID，第一次加入时生成，之后不变';
COMMENT ON COLUMN desktop_instance.network_identity IS '设备 ID 对应的密钥。拿到它就能冒充这台桌面，不能返回给前端';

INSERT INTO sys_config (config_name, config_key, config_value, config_type, builtin, remark, create_by, update_by)
VALUES ('远程桌面-虚拟网络镜像', 'desktop.image.network', 'zyclonite/zerotier:router-1.16.2', 'Y', 1, '桌面加入虚拟网络时使用的 ZeroTier 镜像，本机没有时自动拉取', 'system', 'system')
ON CONFLICT DO NOTHING;

WITH page AS (
    INSERT INTO sys_menu (parent_id, menu_name, menu_type, icon, path, component, permission, sort, create_by, update_by)
    VALUES (0, '虚拟网络', 'menu', 'globe', '/network', 'network/virtual/index', 'network:virtual:list', 1, 'system', 'system')
    RETURNING id
)
INSERT INTO sys_menu (parent_id, menu_name, menu_type, permission, sort, create_by, update_by)
SELECT page.id, b.name, 'btn', b.permission, b.sort, 'system', 'system'
FROM page, (VALUES ('新增网络', 'network:virtual:add', 1),
                   ('编辑网络', 'network:virtual:edit', 2),
                   ('删除网络', 'network:virtual:remove', 3),
                   ('批准与管理设备', 'network:virtual:device', 4)) AS b(name, permission, sort);
