package com.zifang.z.mcp.core.servicehub.service.info;

/** 连接测试结论：真实握手后的服务端应答摘要；凭据不回显。 */
public class ConnectInfo {

    private final boolean ok;
    /** 握手所在步骤的 HTTP 状态码；0 表示请求未发出（网络错误等） */
    private final int status;
    private final String protocolVersion;
    private final String serverName;
    private final String serverVersion;
    /** tools/list 返回的工具数；失败时为 0 */
    private final int toolCount;
    /** 失败说明；成功为 null */
    private final String message;

    public ConnectInfo(boolean ok, int status, String protocolVersion, String serverName,
                       String serverVersion, int toolCount, String message) {
        this.ok = ok;
        this.status = status;
        this.protocolVersion = protocolVersion;
        this.serverName = serverName;
        this.serverVersion = serverVersion;
        this.toolCount = toolCount;
        this.message = message;
    }

    public boolean isOk() {
        return ok;
    }

    public int getStatus() {
        return status;
    }

    public String getProtocolVersion() {
        return protocolVersion;
    }

    public String getServerName() {
        return serverName;
    }

    public String getServerVersion() {
        return serverVersion;
    }

    public int getToolCount() {
        return toolCount;
    }

    public String getMessage() {
        return message;
    }
}
