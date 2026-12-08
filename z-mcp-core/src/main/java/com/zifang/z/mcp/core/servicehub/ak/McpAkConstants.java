package com.zifang.z.mcp.core.servicehub.ak;

/**
 * 接入 AK 的协议约定（future-brain AkConstants 的移植）：请求头、固定前缀与归属类型。
 *
 * <p>AK 是 MCP 客户端门面（/api/mcp/v1/client/mcp）的唯一信任源：服务端按 AK 在
 * mcp_ak 表里的绑定关系反查租户与归属主体，调用方不传租户；请求体与请求头里的
 * 任何租户表达都不参与裁决。
 */
public final class McpAkConstants {

    /** AK 请求头。 */
    public static final String HEADER = "X-Z-AK";

    /** AK 固定前缀，后接随机串。 */
    public static final String PREFIX = "ak_z_";

    /** 归属：个人。 */
    public static final String OWNER_PERSONAL = "PERSONAL";

    /** 归属：应用。 */
    public static final String OWNER_APPLICATION = "APPLICATION";

    private McpAkConstants() {
    }
}
