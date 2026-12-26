-- 移除代码生成器：删除菜单、对应的角色授权和两张配置表，表内数据一并清除。

DELETE FROM sys_menu
WHERE menu_type = 'btn'
  AND parent_id IN (SELECT id FROM sys_menu WHERE component = 'tool/gen/index');
DELETE FROM sys_menu WHERE component = 'tool/gen/index';

-- 「系统工具」目录原本只放代码生成，已无下级时一并删除；放了其他菜单则保留
DELETE FROM sys_menu d
WHERE d.menu_type = 'dir'
  AND d.path = '/tool'
  AND NOT EXISTS (SELECT 1 FROM sys_menu c WHERE c.parent_id = d.id);

-- 清理指向已删除菜单的角色授权
DELETE FROM sys_role_menu rm
WHERE NOT EXISTS (SELECT 1 FROM sys_menu m WHERE m.id = rm.menu_id);

UPDATE sys_role SET remark = '使用开发模块'
WHERE role_code = 'developer' AND remark = '使用代码生成与开发模块';

DROP TABLE IF EXISTS gen_table_column;
DROP TABLE IF EXISTS gen_table;
