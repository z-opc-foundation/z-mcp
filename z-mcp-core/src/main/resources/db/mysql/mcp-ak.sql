-- z-mcp 接入 AK（future-brain sys_ak 的移植）：MySQL 5.7+，utf8mb4；不自动执行。
-- 空库可重复执行；CREATE IF NOT EXISTS 不改变已有表。
-- ak_code 即凭据明文（ak_z_ 前缀 + 随机串，签发时只回一次，之后一律脱敏）；
-- 行上定格归属主体快照（租户/类型/主体），校验时原样还原，请求头里的租户表达不参与裁决。
-- FB 的资源范围行（sys_ak_scope）本波不建：范围治理由后续波次接 AK 审批体系时再加。

CREATE TABLE IF NOT EXISTS `mcp_ak` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '自增主键',
  `ak_code` VARCHAR(128) NOT NULL COMMENT 'AK 凭据明文（ak_z_+随机串），全局唯一，即请求头/Bearer 里的值',
  `ak_name` VARCHAR(100) NOT NULL COMMENT '展示名',
  `enable` TINYINT NOT NULL DEFAULT 1 COMMENT '启用状态：1 启用 / 0 停用',
  `tenant_code` VARCHAR(64) NOT NULL COMMENT '归属租户编码（签发时定格）',
  `owner_type` VARCHAR(16) NOT NULL DEFAULT 'PERSONAL' COMMENT '归属类型：PERSONAL / APPLICATION',
  `owner_id` VARCHAR(64) NOT NULL COMMENT '归属主体 id（X-User-Id，签发时定格）',
  `owner_name` VARCHAR(100) NOT NULL DEFAULT '' COMMENT '归属主体名（签发时定格）',
  `description` VARCHAR(500) NOT NULL DEFAULT '' COMMENT '说明',
  `create_time` DATETIME NULL COMMENT '创建时间',
  `update_time` DATETIME NULL COMMENT '更新时间',
  `create_by` VARCHAR(64) NULL COMMENT '创建人（X-User-Id）',
  `update_by` VARCHAR(64) NULL COMMENT '更新人（X-User-Id）',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_mcp_ak_code` (`ak_code`),
  KEY `idx_mcp_ak_tenant_owner` (`tenant_code`, `owner_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='z-mcp 接入 AK（MCP 客户端门面唯一信任源）';
