-- 登录失败锁定的参数、文件管理菜单、用户导入权限，以及文件表的索引。

INSERT INTO sys_config (config_name, config_key, config_value, config_type, builtin, remark, create_by, update_by)
VALUES
    ('登录安全-连续失败次数上限', 'sys.login.maxFailures', '5', 'Y', 1, '同一账号连续登录失败达到该次数后锁定，填 0 表示不锁定', 'system', 'system'),
    ('登录安全-锁定时长', 'sys.login.lockMinutes', '10', 'Y', 1, '账号锁定的分钟数，到期自动解除；管理员重置密码后立即解除', 'system', 'system')
ON CONFLICT DO NOTHING;

-- 菜单 ID 由数据库生成，避免与已有库中自行新增的菜单冲突；上级菜单已被删除时不再补建
INSERT INTO sys_menu (parent_id, menu_name, menu_type, icon, path, component, permission, sort, visible, status, create_by, update_by)
SELECT p.id, '文件管理', 'menu', 'file', '/system/file', 'system/file/index', 'system:file:list', 8, 1, 1, 'system', 'system'
FROM sys_menu p
WHERE p.menu_type = 'dir' AND p.path = '/system'
  AND NOT EXISTS (SELECT 1 FROM sys_menu m WHERE m.component = 'system/file/index');

INSERT INTO sys_menu (parent_id, menu_name, menu_type, icon, path, component, permission, sort, visible, status, create_by, update_by)
SELECT p.id, '删除文件', 'btn', '', '', '', 'system:file:remove', 1, 1, 1, 'system', 'system'
FROM sys_menu p
WHERE p.component = 'system/file/index'
  AND NOT EXISTS (SELECT 1 FROM sys_menu m WHERE m.permission = 'system:file:remove');

INSERT INTO sys_menu (parent_id, menu_name, menu_type, icon, path, component, permission, sort, visible, status, create_by, update_by)
SELECT p.id, '导入用户', 'btn', '', '', '', 'system:user:import', 5, 1, 1, 'system', 'system'
FROM sys_menu p
WHERE p.component = 'system/user/index'
  AND NOT EXISTS (SELECT 1 FROM sys_menu m WHERE m.permission = 'system:user:import');

-- 下载按存储文件名查找；上传时间用于列表的日期筛选
CREATE UNIQUE INDEX IF NOT EXISTS uk_sys_file_storage_name ON sys_file (storage_name);
CREATE INDEX IF NOT EXISTS idx_sys_file_create_time ON sys_file (create_time);
