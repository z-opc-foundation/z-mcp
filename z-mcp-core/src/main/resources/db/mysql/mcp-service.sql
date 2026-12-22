-- z-mcp 服务定义域：MySQL 5.7+，utf8mb4；不自动执行。
-- 空库可重复执行；CREATE IF NOT EXISTS 不改变已有表。
-- 规模预估：服务百级、服务下工具数十级，draft/published 双 JSON 快照随工具数增长（MEDIUMTEXT）。
-- 工具暴露名全局唯一（跨租户、跨服务与平台自有工具查重在保存、发布、启用与绑定四层校验）；
-- 上游凭据（Cookie/账密/AK 的 JSON 信封）只存 AES-256-GCM 密文三列（密文/IV/密钥版本），
-- 读接口只回 credentialConfigured 布尔；切 none 时三列由 updateStrategy=IGNORED 写 NULL。
-- 发布=draft_config 拷入 published_config 且 status 翻 PUBLISHED；停用=DISABLED，工具从 tools/list 消失。
-- revision 为乐观锁版本号：配置与状态每次写入自增，保存时校验，防止后写覆盖先写。

CREATE TABLE IF NOT EXISTS `mcp_service` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '自增主键',
  `tenant_code` VARCHAR(64) NOT NULL DEFAULT 'default' COMMENT '租户编码（X-Tenant-Code，缺省 default）',
  `code` VARCHAR(64) NOT NULL COMMENT '服务业务编码',
  `name` VARCHAR(100) NOT NULL COMMENT '服务名称',
  `description` VARCHAR(2000) NOT NULL DEFAULT '' COMMENT '服务说明',
  `create_name` VARCHAR(100) NULL COMMENT '创建人展示名，清单归属列用；存量行可空',
  `status` VARCHAR(16) NOT NULL DEFAULT 'DRAFT' COMMENT 'DRAFT 草稿 / PUBLISHED 已发布 / DISABLED 停用',
  `revision` INT NOT NULL DEFAULT 0 COMMENT '乐观锁版本号：每次配置或状态写入自增',
  `draft_config` MEDIUMTEXT NOT NULL COMMENT '草稿配置 JSON：{baseUrl, tools:[{name,description,schema,method,path,query,headers,body}]}',
  `published_config` MEDIUMTEXT NULL COMMENT '发布快照 JSON，消费者工具面以此为准',
  `publish_time` DATETIME NULL COMMENT '最近一次发布时间，卡片展示用',
  `auth_type` VARCHAR(16) NULL COMMENT '上游鉴权方式：none/cookie/password/ak；空=历史行按有无密文回退',
  `cookie_cipher` TEXT NULL COMMENT '上游凭据密文（AES-256-GCM，凭据 JSON 信封或历史裸 Cookie），任何读接口不回显',
  `cookie_iv` VARCHAR(32) NULL COMMENT 'GCM 随机 IV Base64',
  `cookie_key_version` VARCHAR(32) NULL COMMENT '加密密钥版本',
  `create_time` DATETIME NULL COMMENT '创建时间',
  `update_time` DATETIME NULL COMMENT '更新时间',
  `create_by` VARCHAR(64) NULL COMMENT '创建人（X-User-Id，缺省 system）',
  `update_by` VARCHAR(64) NULL COMMENT '更新人（X-User-Id，缺省 system）',
  `is_deleted` INT NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 正常 1 回收站',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_mcp_service_tenant_code` (`tenant_code`, `code`),
  KEY `idx_mcp_service_status` (`tenant_code`, `status`, `is_deleted`, `id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='z-mcp 服务定义域';

-- 存量库升级（MySQL 不支持 ADD COLUMN IF NOT EXISTS，先查 information_schema.COLUMNS 再执行）：
-- ALTER TABLE `mcp_service`
--   ADD COLUMN `create_name` VARCHAR(100) NULL COMMENT '创建人展示名，清单归属列用；存量行可空' AFTER `description`,
--   ADD COLUMN `revision` INT NOT NULL DEFAULT 0 COMMENT '乐观锁版本号：每次配置或状态写入自增' AFTER `status`,
--   ADD COLUMN `is_deleted` INT NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 正常 1 回收站' AFTER `update_by`,
--   DROP KEY `idx_mcp_service_status`,
--   ADD KEY `idx_mcp_service_status` (`tenant_code`, `status`, `is_deleted`, `id`);

-- 版本与操作流水：发布/回滚/草稿保存/停用/启用/删除/复制/恢复各落一行；
-- version 为快照内容 FNV-1a 指纹（8 位十六进制），version_no 为服务内递增序号（v12 便于人工引用），
-- config_snapshot 供回滚恢复生效配置；只有 PUBLISH/ROLLBACK 行可作为回滚目标。
CREATE TABLE IF NOT EXISTS `mcp_service_version` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '自增主键',
  `tenant_code` VARCHAR(64) NOT NULL DEFAULT 'default' COMMENT '租户编码',
  `service_code` VARCHAR(64) NOT NULL COMMENT '服务业务编码',
  `version` VARCHAR(16) NOT NULL COMMENT '版本标识：快照内容指纹（8 位十六进制）',
  `version_no` INT NULL COMMENT '服务内递增版本序号，列表展示 v12；存量行为空',
  `action` VARCHAR(16) NOT NULL DEFAULT 'PUBLISH' COMMENT 'PUBLISH 发布 / ROLLBACK 回滚 / SAVE 草稿保存 / DISABLE 停用 / ENABLE 启用 / DELETE 删除 / CLONE 复制 / RESTORE 恢复',
  `remark` VARCHAR(200) NULL COMMENT '变更备注，发布/回滚时可选填写',
  `config_snapshot` MEDIUMTEXT NOT NULL COMMENT '操作时的配置快照 JSON；PUBLISH/ROLLBACK 行可供回滚',
  `tool_count` INT NOT NULL DEFAULT 0 COMMENT '快照内工具数',
  `operator_id` VARCHAR(64) NULL COMMENT '操作人主体 ID',
  `operator_name` VARCHAR(100) NULL COMMENT '操作人展示名',
  `create_time` DATETIME NULL COMMENT '创建时间',
  `update_time` DATETIME NULL COMMENT '更新时间',
  `create_by` VARCHAR(64) NULL COMMENT '创建人',
  `update_by` VARCHAR(64) NULL COMMENT '更新人',
  `is_deleted` INT NOT NULL DEFAULT 0 COMMENT '逻辑归档：0 在线 1 超过留存上限被归档',
  PRIMARY KEY (`id`),
  KEY `idx_mcp_service_version` (`tenant_code`, `service_code`, `is_deleted`, `id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='MCP 服务版本快照与操作记录';
