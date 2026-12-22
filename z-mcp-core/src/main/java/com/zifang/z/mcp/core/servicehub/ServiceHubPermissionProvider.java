package com.zifang.z.mcp.core.servicehub;

/**
 * 连接管理权限提供方 SPI：是否按租户全量操作 MCP 服务（持有连接管理权限）；
 * 返回 false 时操作收敛到本人名下（与连接市场「我创建的服务」同口径）。
 *
 * <p>z-mcp 独立部署没有登录权限体系，starter 缺省装配恒 true；
 * 宿主（如 all-in-one）可声明自己的实现覆盖，按 4A/角色权限裁决。
 */
public interface ServiceHubPermissionProvider {

    boolean tenantWide(String tenantCode, String actorId);
}
