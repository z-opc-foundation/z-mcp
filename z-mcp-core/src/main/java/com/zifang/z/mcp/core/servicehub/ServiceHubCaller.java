package com.zifang.z.mcp.core.servicehub;

/**
 * 服务定义域调用人上下文（由 starter 控制器从请求头与权限提供方解析）。
 *
 * <p>tenant=租户编码；actorId=登录主体 ID；actorName=展示名；
 * tenantWide=是否持有连接管理权限（按租户全量操作），否则收敛到本人名下。
 */
public final class ServiceHubCaller {

    private final String tenant;
    private final String actorId;
    private final String actorName;
    private final boolean tenantWide;

    public ServiceHubCaller(String tenant, String actorId, String actorName, boolean tenantWide) {
        this.tenant = tenant;
        this.actorId = actorId;
        this.actorName = actorName == null || actorName.trim().isEmpty() ? actorId : actorName.trim();
        this.tenantWide = tenantWide;
    }

    public String getTenant() {
        return tenant;
    }

    public String getActorId() {
        return actorId;
    }

    public String getActorName() {
        return actorName;
    }

    public boolean isTenantWide() {
        return tenantWide;
    }
}
