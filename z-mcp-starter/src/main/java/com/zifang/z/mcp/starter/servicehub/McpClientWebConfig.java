package com.zifang.z.mcp.starter.servicehub;

import com.zifang.z.mcp.core.servicehub.ak.McpAkClientInterceptor;
import com.zifang.z.mcp.core.servicehub.ak.McpAkService;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * MCP 客户端门面的拦截器挂载：AK 校验与归属主体还原只作用于
 * {@code /api/mcp/v1/client/mcp/**}，不碰宿主其它端点。
 * 该配置随服务定义域装配（ZMcpServiceHubAutoConfiguration 的组件扫描），
 * 纯进程用法没有 AK 域，门面也不存在。
 */
@Configuration
public class McpClientWebConfig implements WebMvcConfigurer {

    private final McpAkClientInterceptor akInterceptor;

    public McpClientWebConfig(McpAkService akService) {
        this.akInterceptor = new McpAkClientInterceptor(akService);
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(akInterceptor)
                .addPathPatterns(McpAkClientInterceptor.PATH_PATTERN);
    }
}
