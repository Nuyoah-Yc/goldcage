-- 每台桌面只用一个数据卷，不再设置各目录的存放位置，也不再共享宿主机目录；全部桌面共用同一个镜像。
-- 原来分开存放的目录记在 import_sources，桌面下次重建容器时复制进数据卷，然后清空本列；原来的数据卷和宿主机目录不删除。
ALTER TABLE desktop_instance RENAME COLUMN home_source TO data_volume;
ALTER TABLE desktop_instance ADD COLUMN import_sources VARCHAR(2600);

UPDATE desktop_instance
SET import_sources = '/skills=' || skills_source || E'\n/workspace/Desktop=' || desktop_source
    || E'\n/workspace/Downloads=' || downloads_source || E'\n/workspace/code=' || code_source;

-- 用户数据原来在宿主机目录的，换成新的数据卷，原目录同样在重建时复制进来
UPDATE desktop_instance
SET import_sources = '/config=' || data_volume || E'\n' || import_sources, data_volume = 'desktop_data_' || instance_key
WHERE data_volume LIKE '%/%';

ALTER TABLE desktop_instance DROP COLUMN skills_source, DROP COLUMN desktop_source, DROP COLUMN downloads_source, DROP COLUMN code_source, DROP COLUMN image;
ALTER INDEX uk_desktop_instance_home RENAME TO uk_desktop_instance_data_volume;
COMMENT ON COLUMN desktop_instance.data_volume IS '数据卷，保存这台桌面的全部文件';
COMMENT ON COLUMN desktop_instance.import_sources IS '等待合并进数据卷的旧目录，每行为「桌面内路径=数据卷名或宿主机目录」；合并后为空';

UPDATE sys_config
SET config_name = '远程桌面-桌面镜像', remark = '全部桌面共用的本机镜像，修改后各桌面重启时生效'
WHERE config_key = 'desktop.image.default';
