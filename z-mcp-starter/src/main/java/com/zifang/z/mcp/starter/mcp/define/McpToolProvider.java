package com.zifang.z.mcp.starter.mcp.define;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 注解式工具提供者（future-brain @McpToolProvider 的移植）：标在 Spring bean 类上，
 * 启动后由 {@code McpToolAnnotationRegistrar} 把类内全部 {@link McpTool} 方法
 * 注册进 {@code McpRegistry}。
 *
 * <p>{@code code} 非空时作为注册表里的 server 名（命名空间，撞名时工具会带
 * {@code code__} 前缀），缺省归入 {@code annotation} 命名空间。
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface McpToolProvider {

    /** 提供者编码，作为注册表命名空间；空则归入 annotation 命名空间。 */
    String code() default "";

    /** 提供者展示名（预留，工具广告目前只按工具粒度描述）。 */
    String name() default "";

    /** 提供者说明；工具方法未写 description 时的兜底描述。 */
    String description() default "";
}
