package com.zifang.z.mcp.starter.mcp;

import com.zifang.z.mcp.core.registry.McpRegistry;
import com.zifang.z.mcp.core.servicehub.ak.McpAkContext;
import com.zifang.z.mcp.starter.mcp.define.McpAccessPolicy;

/**
 * client 自动暴露工具的访问裁决：AK 已认证的请求可调全部由
 * {@link McpClientAutoExposeRegistrar} 注册的工具（server 分组 = client）。
 *
 * <p>与域内白名单（kb/ontology/memory）是 OR 组合，只放行 client 域工具，
 * 不影响其余工具的可见性与既有白名单语义。
 */
public class McpClientToolsAccessPolicy implements McpAccessPolicy {

    private final McpRegistry registry;

    public McpClientToolsAccessPolicy(McpRegistry registry) {
        this.registry = registry;
    }

    @Override
    public boolean isAuthenticated() {
        return McpAkContext.get() != null;
    }

    @Override
    public boolean isAllowed(String toolName) {
        McpRegistry.ToolEntry entry = registry.lookup(toolName);
        return entry != null && McpClientAutoExposeRegistrar.SERVER_NAME.equals(entry.serverName);
    }
}
