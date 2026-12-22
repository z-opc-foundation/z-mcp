package com.zifang.z.mcp.core.servicehub;

/**
 * MCP 工具调用审计回调（服务定义域动态工具每次调用成功后/失败时调用，旁路失败不影响调用结果）。
 */
public interface ServiceHubCallAuditor {

    /**
     * @param tenantCode  租户编码
     * @param serviceCode 服务业务编码
     * @param toolName    工具名
     * @param success     是否成功（上游 2xx/3xx 记成功）
     * @param error       失败原因摘要（成功时 null）
     * @param durationMs  调用耗时毫秒
     */
    void record(String tenantCode, String serviceCode, String toolName,
                boolean success, String error, long durationMs);
}
