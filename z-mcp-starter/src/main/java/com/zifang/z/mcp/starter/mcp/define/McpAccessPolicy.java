package com.zifang.z.mcp.starter.mcp.define;

/**
 * 注解式工具的访问裁决 SPI（future-brain McpAccessPolicy 的移植）。
 *
 * <p>门面（/api/mcp/v1/client/mcp）在 tools/list 与 tools/call 前逐个询问容器里
 * 全部 {@code McpAccessPolicy} bean：任一 bean 同时满足
 * {@code isAuthenticated() && isAllowed(toolName)} 即放行（OR 组合，FB 同语义）。
 *
 * <p>安全侧取"默认全拒绝"：starter 自带一个恒拒绝的兜底实现（容器里没有其他
 * 实现时生效），因此不写任何策略时注解工具对门面不可见、不可调，存量协议端点
 * （/mcp）不受影响。白名单按域落地时实现本接口注册为 bean 即可。
 */
public interface McpAccessPolicy {

    /**
     * 当前请求上下文是否已认证。门面由 AK 拦截器还原归属主体，
     * 实现可从 {@code com.zifang.z.mcp.core.servicehub.ak.McpAkContext} 读取。
     */
    boolean isAuthenticated();

    /** 给定工具名是否允许访问（含可见性：不允许的工具不出现在 tools/list）。 */
    boolean isAllowed(String toolName);
}
