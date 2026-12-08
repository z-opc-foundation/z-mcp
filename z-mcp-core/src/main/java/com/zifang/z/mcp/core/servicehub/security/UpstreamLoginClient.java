package com.zifang.z.mcp.core.servicehub.security;

/**
 * 上游账密登录钩子（future-brain McpApexLoginClient 的去 Apex 化抽象）：
 * password 鉴权方式用一套账号密码换一份可直接作为 Cookie 头的会话文本。
 *
 * <p>宿主可声明自己的实现 bean 覆盖内置通用实现；实现必须做到：
 * 账密只在本次调用的内存中出现，不进日志、异常文案与任何返回对象。
 */
public interface UpstreamLoginClient {

    /**
     * 登录一次并返回可直接作为 {@code Cookie} 请求头的文本（形如 {@code "k=v; k2=v2"}）。
     * 失败抛 {@link com.zifang.z.mcp.core.servicehub.ServiceHubException}（AUTH_LOGIN_FAILED）。
     *
     * @param tenantCode 目标租户编码（可空，由实现决定是否使用）
     * @param accountNo  账号
     * @param password   明文密码
     */
    String login(String tenantCode, String accountNo, String password);
}
