package com.zifang.z.mcp.core.servicehub.domain.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.zifang.z.mcp.core.servicehub.domain.McpServiceEntity;

/**
 * mcp_service 基础持久化。
 *
 * <p>不加 {@code @Mapper}：由 ZMcpServiceHubAutoConfiguration 的
 * {@code @MapperScan} 在条件装配内注册（z-mcp 没有全局 mapper 扫描，
 * 注解会把 mapper 拖进任何启用 mybatis 的宿主）。
 */
public interface McpServiceMapper extends BaseMapper<McpServiceEntity> {
}
