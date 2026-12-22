package com.zifang.z.mcp.starter.mcp;

import com.zifang.util.json.JsonUtil;
import com.zifang.z.mcp.api.dto.ToolAnnotations;
import com.zifang.z.mcp.core.json.Wire;
import com.zifang.z.mcp.core.registry.McpRegistry;
import com.zifang.z.mcp.starter.mcp.define.McpTool;
import com.zifang.z.mcp.starter.mcp.define.McpToolException;
import com.zifang.z.mcp.starter.mcp.define.McpToolProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.core.MethodIntrospector;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.util.ReflectionUtils;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.TypeVariable;
import java.util.LinkedHashMap;
import java.util.Map;
import com.zifang.util.core.lang.StringUtil;

/**
 * 注解式工具注册器（future-brain McpToolRegistry 的移植）：单例就绪后扫描容器里
 * 全部带 {@link McpToolProvider} 的 bean，把 {@link McpTool} 方法注册进
 * {@link McpRegistry}。
 *
 * <p>与 FB 的取舍：
 * <ul>
 *   <li>注册失败（重名/方法形态不合法/Schema 不合法）同样 fail-fast——注解工具是
 *       开发者写死的契约，静默丢弃一个工具比启动失败更难排查；</li>
 *   <li>提供者下一个工具方法都没有时只记 WARN 不阻断启动（FB 会失败；
 *       这类"占位提供者"在多模块宿主里并不少见）；</li>
 *   <li>工具结果不预先序列化成 JSON 文本，Map/List 直传（协议层给 structuredContent），
 *       String 直传文本，其余 POJO 转成等价 JSON 树——比 FB 的"一律 mapper.writeValueAsString"
 *       多保住一层结构。</li>
 * </ul>
 */
public class McpToolAnnotationRegistrar implements SmartInitializingSingleton {

    private static final Logger log = LoggerFactory.getLogger(McpToolAnnotationRegistrar.class);

    /** code 缺省时的命名空间。 */
    public static final String DEFAULT_SERVER = "annotation";

    /** 注解 inputSchema 缺省时的入参形态：任意 JSON 对象。 */
    static final String DEFAULT_INPUT_SCHEMA = "{\"type\":\"object\"}";

    private final ConfigurableListableBeanFactory beanFactory;
    private final McpRegistry registry;

    public McpToolAnnotationRegistrar(ConfigurableListableBeanFactory beanFactory, McpRegistry registry) {
        this.beanFactory = beanFactory;
        this.registry = registry;
    }

    @Override
    public void afterSingletonsInstantiated() {
        for (String beanName : beanFactory.getBeanDefinitionNames()) {
            Class<?> type;
            try {
                type = beanFactory.getType(beanName);
            } catch (RuntimeException e) {
                // 无法解析类型的定义（延迟/占位等）跳过，不影响其余注册
                continue;
            }
            if (type == null) {
                continue;
            }
            boolean candidate = AnnotatedElementUtils.hasAnnotation(type, McpToolProvider.class);
            if (!candidate) {
                continue;
            }
            try {
                register(beanFactory.getBean(beanName));
            } catch (RuntimeException e) {
                throw new IllegalStateException("MCP 注解工具注册失败：bean " + beanName + " — "
                        + e.getMessage(), e);
            }
        }
    }

    /** 注册一个提供者 bean 的全部工具方法。 */
    public void register(Object bean) {
        if (bean == null) {
            return;
        }
        Class<?> targetClass = AopUtils.getTargetClass(bean);
        McpToolProvider provider = AnnotatedElementUtils.findMergedAnnotation(targetClass, McpToolProvider.class);
        if (provider == null) {
            return;
        }
        String providerDescription = trim(provider.description());
        String serverName = trim(provider.code());
        if (serverName.isEmpty()) {
            serverName = DEFAULT_SERVER;
        }
        Map<Method, McpTool> methods = MethodIntrospector.selectMethods(targetClass,
                (MethodIntrospector.MetadataLookup<McpTool>)
                        method -> AnnotatedElementUtils.findMergedAnnotation(method, McpTool.class));
        if (methods.isEmpty()) {
            log.warn("MCP tool provider {} ({}) has no @McpTool methods", targetClass.getName(), serverName);
            return;
        }
        Map<String, Method> seen = new LinkedHashMap<String, Method>();
        java.util.List<String> effectiveNames = new java.util.ArrayList<String>();
        int count = 0;
        for (Map.Entry<Method, McpTool> entry : methods.entrySet()) {
            Method method = entry.getKey();
            McpTool tool = entry.getValue();
            ReflectionUtils.makeAccessible(method);
            effectiveNames.add(registerTool(bean, targetClass, serverName, providerDescription,
                    method, tool, seen));
            count++;
        }
        String groupCode = trim(provider.code());
        String groupName = trim(provider.name());
        if (!groupCode.isEmpty() && !groupName.isEmpty()) {
            registry.registerProviderGroup(groupCode, groupName, providerDescription,
                    effectiveNames);
        }
        log.info("MCP 注解工具注册完成：provider={}, tools={}", targetClass.getName(), count);
    }

    private String registerTool(Object bean, Class<?> targetClass, String serverName,
                                String providerDescription, Method method, McpTool tool,
                                Map<String, Method> seen) {
        String name = trim(tool.name());
        if (name.isEmpty()) {
            throw new IllegalArgumentException(
                    "工具名必填：" + targetClass.getName() + "#" + method.getName());
        }
        Method previous = seen.get(name);
        if (previous != null) {
            throw new IllegalArgumentException("提供者内工具名重复：" + name
                    + " (" + previous.getName() + " / " + method.getName() + ")");
        }
        String description = trim(tool.description());
        if (description.isEmpty()) {
            description = providerDescription;
        }
        if (description.isEmpty()) {
            throw new IllegalArgumentException("工具 " + name + " 缺少 description"
                    + "（方法与提供者注解都未提供）");
        }
        String schemaJson = inputSchemaOf(name, tool.inputSchema());
        validateMethodShape(targetClass, method);
        seen.put(name, method);
        final Object target = bean;
        final Method invocable = method;
        return registry.tool(name)
                .server(serverName)
                .description(description)
                .inputSchema(schemaJson)
                .annotations(new ToolAnnotations(null, tool.readOnly(), tool.destructive(),
                        tool.idempotent(), null))
                .register(arguments -> invokeTool(target, invocable, arguments));
    }

    /** 方法形态校验：public、非 static、非 varargs、参数至多一个且可绑定。 */
    private void validateMethodShape(Class<?> targetClass, Method method) {
        if (!Modifier.isPublic(method.getModifiers())) {
            throw new IllegalArgumentException(
                    "工具方法必须 public：" + targetClass.getName() + "#" + method.getName());
        }
        if (Modifier.isStatic(method.getModifiers())) {
            throw new IllegalArgumentException(
                    "工具方法不允许 static：" + targetClass.getName() + "#" + method.getName());
        }
        if (method.isVarArgs()) {
            throw new IllegalArgumentException(
                    "工具方法不允许 varargs：" + targetClass.getName() + "#" + method.getName());
        }
        if (method.getParameterCount() > 1) {
            throw new IllegalArgumentException("工具方法至多一个参数（无参 / Map / POJO）："
                    + targetClass.getName() + "#" + method.getName());
        }
        if (method.getParameterCount() == 1) {
            Class<?> raw = method.getParameterTypes()[0];
            if (raw.isPrimitive() || CharSequence.class.isAssignableFrom(raw)) {
                throw new IllegalArgumentException("工具参数不支持基本类型/String（用包装类型或 POJO）："
                        + targetClass.getName() + "#" + method.getName());
            }
            if (method.getGenericParameterTypes()[0] instanceof TypeVariable) {
                throw new IllegalArgumentException("工具参数不支持泛型变量："
                        + targetClass.getName() + "#" + method.getName());
            }
        }
    }

    /** inputSchema 注解：空用 {"type":"object"}；给了就必须是 JSON 对象。 */
    private String inputSchemaOf(String toolName, String schemaAttr) {
        String attr = trim(schemaAttr);
        if (attr.isEmpty()) {
            return DEFAULT_INPUT_SCHEMA;
        }
        Object node = Wire.read(attr);
        if (!Wire.isObject(node)) {
            throw new IllegalArgumentException("工具 " + toolName
                    + " 的 inputSchema 必须是 JSON 对象文本");
        }
        return Wire.write(node);
    }

    // -------------------------------------------------------------- 执行绑定

    private static Object invokeTool(Object bean, Method method, Map<String, Object> arguments) {
        Object[] params = bindArguments(method, arguments == null
                ? new LinkedHashMap<String, Object>() : arguments);
        try {
            Object result = method.invoke(bean, params);
            return normalize(result);
        } catch (McpToolException e) {
            throw e;
        } catch (InvocationTargetException e) {
            Throwable cause = e.getTargetException() == null ? e : e.getTargetException();
            if (cause instanceof McpToolException) {
                throw (McpToolException) cause;
            }
            log.warn("MCP 注解工具执行失败: {}", method.getName(), cause);
            throw new McpToolException("工具执行失败");
        } catch (IllegalAccessException e) {
            log.warn("MCP 注解工具不可访问: {}", method.getName(), e);
            throw new McpToolException("工具执行失败");
        }
    }

    /**
     * 结果规整：JSON 类型直传（String/Map/List/标量/CallToolResult 协议层各自有出路），
     * 其余 POJO 转成等价 JSON 树，避免协议层把对象 toString 成 Java 文本。
     */
    private static Object normalize(Object result) {
        if (result == null || result instanceof String || result instanceof Number
                || result instanceof Boolean || result instanceof Map || result instanceof java.util.List) {
            return result;
        }
        return JsonUtil.parse(JsonUtil.toJson(result));
    }

    /** 参数绑定：无参忽略入参；Map 直接收全量；POJO 按字段绑定。 */
    private static Object[] bindArguments(Method method, Map<String, Object> arguments) {
        if (method.getParameterCount() == 0) {
            return new Object[0];
        }
        Class<?> raw = method.getParameterTypes()[0];
        if (Map.class.isAssignableFrom(raw)) {
            return new Object[]{arguments};
        }
        try {
            return new Object[]{JsonUtil.fromJson(Wire.write(arguments), raw)};
        } catch (RuntimeException e) {
            throw new McpToolException("工具参数绑定失败：" + e.getMessage());
        }
    }

    private static String trim(String value) {
        return StringUtil.trimToEmpty(value);
    }
}
