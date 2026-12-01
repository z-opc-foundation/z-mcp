package com.zifang.z.mcp.core.servicehub.service.info;

/**
 * 在线调试原始结果：非 2xx 时 status 保留真实码、body 为截断正文。
 */
public class DebugInfo {

    /** 上游 HTTP 状态码；0 表示未发出请求（配置或网络错误） */
    private final int status;
    private final String body;
    private final boolean truncated;
    /** 调用未发出时的失败说明 */
    private final String message;

    public DebugInfo(int status, String body, boolean truncated, String message) {
        this.status = status;
        this.body = body;
        this.truncated = truncated;
        this.message = message;
    }

    public int getStatus() {
        return status;
    }

    public String getBody() {
        return body;
    }

    public boolean isTruncated() {
        return truncated;
    }

    public String getMessage() {
        return message;
    }
}
