-- 桌面的使用人：分配后，对方在「我的桌面」里可以打开、启动、停止和重启它，不需要任何后台菜单权限。
CREATE TABLE desktop_user (
    desktop_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    create_by VARCHAR(64),
    create_time TIMESTAMP(0) NOT NULL DEFAULT LOCALTIMESTAMP(0),
    PRIMARY KEY (desktop_id, user_id)
);
CREATE INDEX idx_desktop_user_user ON desktop_user (user_id);
COMMENT ON TABLE desktop_user IS '远程桌面的使用人';
COMMENT ON COLUMN desktop_user.desktop_id IS '桌面主键，见 desktop_instance';
COMMENT ON COLUMN desktop_user.user_id IS '用户主键，见 sys_user';
COMMENT ON COLUMN desktop_user.create_by IS '分配人账号';
COMMENT ON COLUMN desktop_user.create_time IS '分配时间';

-- 等于把桌面交给别人使用，单独授权
INSERT INTO sys_menu (parent_id, menu_name, menu_type, permission, sort, create_by, update_by)
SELECT id, '分配使用人', 'btn', 'desktop:instance:assign', 10, 'system', 'system'
FROM sys_menu
WHERE permission = 'desktop:instance:list' AND menu_type = 'menu';

-- 新建用户必须选择角色，给只使用桌面的人准备一个没有后台菜单的角色
INSERT INTO sys_role (role_name, role_code, data_scope, sort, status, builtin, remark, create_by, update_by)
VALUES ('桌面用户', 'desktop_user', 'SELF', 7, 1, 0, '只使用分配给自己的桌面，没有后台菜单', 'system', 'system')
ON CONFLICT DO NOTHING;
