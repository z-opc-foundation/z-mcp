-- z-mcp 服务定义域：MySQL 5.7+，utf8mb4；不自动执行。
-- 空库可重复执行；CREATE IF NOT EXISTS 不改变已有表。
-- 规模预估：服务百级、服务下工具数十级，draft/published 双 JSON 快照随工具数增长（MEDIUMTEXT）。
-- 工具暴露名租户内全局唯一（跨服务+注册表查重在保存与绑定两层校验）；
-- 上游凭据（Cookie/账密/AK 的 JSON 信封）只存 AES-256-GCM 密文三列（密文/IV/密钥版本），
-- 读接口只回 credentialConfigured 布尔；切 none 时三列由 updateStrategy=IGNORED 写 NULL。
-- 发布=draft_config 拷入 published_config 且 status 翻 PUBLISHED；停用=DISABLED，工具从 tools/list 消失。

CREATE TABLE IF NOT EXISTS `mcp_service` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '自增主键',
  `tenant_code` VARCHAR(64) NOT NULL DEFAULT 'default' COMMENT '租户编码（X-Tenant-Code，缺省 default）',
  `code` VARCHAR(64) NOT NULL COMMENT '服务业务编码',
  `name` VARCHAR(100) NOT NULL COMMENT '服务名称',
  `description` VARCHAR(2000) NOT NULL DEFAULT '' COMMENT '服务说明',
  `status` VARCHAR(16) NOT NULL DEFAULT 'DRAFT' COMMENT 'DRAFT 草稿 / PUBLISHED 已发布 / DISABLED 停用',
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
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_mcp_service_tenant_code` (`tenant_code`, `code`),
  KEY `idx_mcp_service_status` (`tenant_code`, `status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='z-mcp 服务定义域';
