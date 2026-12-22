package com.zifang.z.mcp.core.servicehub;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 服务定义域运行参数 {@code z.mcp.service-hub.*}。
 *
 * <p>与 future-brain future-mcp-hub 的 McpHubProperties 同构，两点差异：
 * 密钥缺省给一把<strong>仅限开发</strong>的固定密钥（移植目标是"没有配置也能把域跑起来"，
 * 生产必须显式覆盖）；没有多实例周期对账（z-mcp 单进程语义，重启重建走 ApplicationRunner）。
 */
@ConfigurationProperties(prefix = "z.mcp.service-hub")
public class ServiceHubProperties {

    /**
     * 开发缺省密钥的原文（32 字节，AES-256）。<strong>仅限开发</strong>：
     * 生产环境必须用 z.mcp.service-hub.cookie-key 覆盖为独立随机密钥。
     */
    static final String DEV_KEY_MATERIAL = "zmcp-service-hub-development-key";

    /**
     * 当前 Cookie 加密密钥（AES-256，Base64 编码的 32 字节密钥）。
     * 缺省 = 开发固定密钥，仅限开发环境。
     */
    private String cookieKey = java.util.Base64.getEncoder()
            .encodeToString(DEV_KEY_MATERIAL.getBytes(java.nio.charset.StandardCharsets.UTF_8));

    /** 当前密钥版本号，写入新密文。 */
    private String cookieKeyVersion = "1";

    /** 历史版本密钥，用于解密旧密文。 */
    private Map<String, String> previousCookieKeys = new LinkedHashMap<String, String>();

    /** 上游连接超时毫秒。 */
    private int upstreamConnectTimeoutMillis = 10_000;

    /** 上游读超时毫秒。 */
    private int upstreamReadTimeoutMillis = 30_000;

    /** 上游响应正文读取上限字节，超出截断。 */
    private int upstreamMaxResponseBytes = 2_000_000;

    /**
     * 上游账密登录地址（password 鉴权方式的内置通用登录实现用）：
     * 空 = 未配置，password 方式显式失败（CREDENTIAL_UNAVAILABLE），不猜缺省地址。
     * 复杂握手（验证码/选组织）的上游由宿主声明自己的 UpstreamLoginClient bean 覆盖。
     */
    private String upstreamLoginUrl = "";

    /** 账密换来的会话 Cookie 缓存 TTL 秒数（按租户+服务缓存，401/403 触发重登）。 */
    private int passwordSessionTtlSeconds = 1800;

    /**
     * 出站域名白名单（精确或子域后缀）：仅这些主机允许解析到内网等受限地址。
     * 缺省为空（不放行任何受限地址）；本地联调可在 local profile 配置 127.0.0.1。
     */
    private java.util.List<String> egressAllowedHosts = new java.util.ArrayList<String>();

    /** 每个 MCP 服务在线保留的最近版本流水条数；超出部分自动归档，可查询/导出保留。≤0 时回退默认 100。 */
    private int versionRetentionLimit = 100;

    public String getCookieKey() {
        return cookieKey;
    }

    public void setCookieKey(String cookieKey) {
        this.cookieKey = cookieKey;
    }

    public String getCookieKeyVersion() {
        return cookieKeyVersion;
    }

    public void setCookieKeyVersion(String cookieKeyVersion) {
        this.cookieKeyVersion = cookieKeyVersion;
    }

    public Map<String, String> getPreviousCookieKeys() {
        return previousCookieKeys;
    }

    public void setPreviousCookieKeys(Map<String, String> previousCookieKeys) {
        this.previousCookieKeys = previousCookieKeys == null
                ? new LinkedHashMap<String, String>() : previousCookieKeys;
    }

    public int getUpstreamConnectTimeoutMillis() {
        return upstreamConnectTimeoutMillis;
    }

    public void setUpstreamConnectTimeoutMillis(int upstreamConnectTimeoutMillis) {
        this.upstreamConnectTimeoutMillis = upstreamConnectTimeoutMillis;
    }

    public int getUpstreamReadTimeoutMillis() {
        return upstreamReadTimeoutMillis;
    }

    public void setUpstreamReadTimeoutMillis(int upstreamReadTimeoutMillis) {
        this.upstreamReadTimeoutMillis = upstreamReadTimeoutMillis;
    }

    public int getUpstreamMaxResponseBytes() {
        return upstreamMaxResponseBytes;
    }

    public void setUpstreamMaxResponseBytes(int upstreamMaxResponseBytes) {
        this.upstreamMaxResponseBytes = upstreamMaxResponseBytes;
    }

    public String getUpstreamLoginUrl() {
        return upstreamLoginUrl;
    }

    public void setUpstreamLoginUrl(String upstreamLoginUrl) {
        this.upstreamLoginUrl = upstreamLoginUrl == null ? "" : upstreamLoginUrl;
    }

    public int getPasswordSessionTtlSeconds() {
        return passwordSessionTtlSeconds;
    }

    public void setPasswordSessionTtlSeconds(int passwordSessionTtlSeconds) {
        this.passwordSessionTtlSeconds = passwordSessionTtlSeconds;
    }

    public java.util.List<String> getEgressAllowedHosts() {
        return egressAllowedHosts;
    }

    public void setEgressAllowedHosts(java.util.List<String> egressAllowedHosts) {
        this.egressAllowedHosts = egressAllowedHosts == null
                ? new java.util.ArrayList<String>() : egressAllowedHosts;
    }

    public int getVersionRetentionLimit() {
        return versionRetentionLimit;
    }

    public void setVersionRetentionLimit(int versionRetentionLimit) {
        this.versionRetentionLimit = versionRetentionLimit;
    }
}
