-- 桌面只保存标识，引用「参数配置」里的共享数据。已有桌面默认不引用。
ALTER TABLE sys_config ALTER COLUMN config_value TYPE VARCHAR(8192);
ALTER TABLE desktop_instance ADD COLUMN hardware_key VARCHAR(64);
COMMENT ON COLUMN desktop_instance.hardware_key IS '硬件配置标识，对应 sys_config 中的 desktop.hardware.<标识>';

INSERT INTO sys_config (config_name, config_key, config_value, config_type, builtin, remark, create_by, update_by)
VALUES ('远程桌面-办公机硬件', 'desktop.hardware.office',
        '{"cpuModel":"Intel Core i5-12400","cpuCores":6,"threadsPerCore":2,"diskModel":"NVMe SSD","diskSizeGb":512,"boardVendor":"ASUSTeK COMPUTER INC.","boardName":"PRIME B660M-A D4","memoryMb":16384,"networkAdapters":["Intel Ethernet Controller I225-V"],"monitors":["Office Display 1920x1080"],"gpuModels":["Intel UHD Graphics 730"]}',
        'Y', 1, '桌面填 office 即可引用。修改后重启引用的桌面生效。可复制到 desktop.hardware.其他标识。', 'system', 'system')
ON CONFLICT DO NOTHING;
