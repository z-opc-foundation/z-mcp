package com.zifang.z.mcp.starter.mcp.define;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 注解式工具方法（future-brain @McpTool 的移植）：标在
 * {@link McpToolProvider} bean 的 public 方法上。
 *
 * <p>参数绑定：无参 / {@code Map<String,Object>}（收全量入参）/
 * 单个 POJO（入参 JSON 按字段绑定）。返回值任意可 JSON 序列化对象，
 * 由协议层包成 content 返回。
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface McpTool {

    /** 工具名，注册表内唯一；与内置/外部工具撞名时按注册表规则加命名空间前缀。 */
    String name();

    /** 工具说明；空则回退提供者 description。 */
    String description() default "";

    /** 只读提示：true 表示不产生可观察的副作用。 */
    boolean readOnly() default false;

    /** 破坏性提示：协议默认 true（最危险），显式声明 false 才会被客户端按安全处理。 */
    boolean destructive() default true;

    /** 幂等提示：同参重复调用效果是否一致。 */
    boolean idempotent() default false;

    /** JSON Schema（JSON 对象文本）；空则用 {"type":"object"}（任意对象入参）。 */
    String inputSchema() default "";
}
