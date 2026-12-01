package com.zifang.z.mcp.core.servicehub.executor;

/**
 * 上游调用原始结果；正文已按配置上限截断，凭据永不进入本对象。
 */
public class UpstreamResult {

    private final int status;
    private final String body;
    private final boolean truncated;

    public UpstreamResult(int status, String body, boolean truncated) {
        this.status = status;
        this.body = body;
        this.truncated = truncated;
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
}
