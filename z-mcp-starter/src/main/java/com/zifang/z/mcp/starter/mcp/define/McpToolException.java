package com.zifang.z.mcp.starter.mcp.define;

/**
 * 注解式工具的显式业务失败（future-brain McpToolException 的移植）。
 *
 * <p>工具方法抛出本异常时，message 会原样作为 {@code isError=true} 的文本内容
 * 返回给客户端——文案是写给 LLM/用户看的，应当可读、可纠正；
 * 其他异常一律收拢成"工具执行失败"，不把内部堆栈细节泄给客户端。
 */
public class McpToolException extends RuntimeException {

    public McpToolException(String message) {
        super(message);
    }

    public McpToolException(String message, Throwable cause) {
        super(message, cause);
    }
}
