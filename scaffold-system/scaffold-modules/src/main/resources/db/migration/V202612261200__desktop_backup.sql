-- 桌面数据的备份与恢复：单独授权。恢复会覆盖现有数据，备份里含登录状态。
-- 备份清单以备份目录为准，不建表，见 DesktopBackups。
INSERT INTO sys_menu (parent_id, menu_name, menu_type, permission, sort, create_by, update_by)
SELECT id, '备份与恢复', 'btn', 'desktop:instance:backup', 9, 'system', 'system'
FROM sys_menu
WHERE permission = 'desktop:instance:list' AND menu_type = 'menu';
