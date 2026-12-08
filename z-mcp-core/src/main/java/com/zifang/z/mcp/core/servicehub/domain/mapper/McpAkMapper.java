package com.zifang.z.mcp.core.servicehub.domain.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.zifang.z.mcp.core.servicehub.ak.McpAkEntity;

/**
 * 接入 AK mapper；与 McpServiceMapper 同包，由 ZMcpServiceHubAutoConfiguration
 * 的 @MapperScan 统一注册。
 */
public interface McpAkMapper extends BaseMapper<McpAkEntity> {
}
