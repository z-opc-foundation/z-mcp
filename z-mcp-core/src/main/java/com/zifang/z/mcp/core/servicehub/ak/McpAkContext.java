package com.zifang.z.mcp.core.servicehub.ak;

/**
 * AK 归属主体上下文（future-brain AkPrincipalContext 的对位物）：由
 * {@link McpAkClientInterceptor} 在门面请求上装载、请求结束对称回收。
 * 各域访问裁决（McpAccessPolicy 实现）从这里读当前 AK 的归属快照。
 */
public final class McpAkContext {

    private static final ThreadLocal<McpAkIdentity> HOLDER = new ThreadLocal<McpAkIdentity>();

    private McpAkContext() {
    }

    public static void set(McpAkIdentity identity) {
        HOLDER.set(identity);
    }

    /** 当前请求的 AK 归属快照；非门面链路（无 AK）为 null。 */
    public static McpAkIdentity get() {
        return HOLDER.get();
    }

    public static void clear() {
        HOLDER.remove();
    }
}
