package com.zifang.z.mcp.core.servicehub;

/**
 * 服务定义域业务异常：携带 54xxx 号段错误码与中文文案，
 * 由 z-mcp-starter 的 McpServiceController 映射为 {@code Result} 失败信封。
 */
public class ServiceHubException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final int code;

    public ServiceHubException(int code, String message) {
        super(message);
        this.code = code;
    }

    public ServiceHubException(ServiceHubStatusCode status) {
        this(status.getCode(), status.getMessage());
    }

    public int getCode() {
        return code;
    }
}
