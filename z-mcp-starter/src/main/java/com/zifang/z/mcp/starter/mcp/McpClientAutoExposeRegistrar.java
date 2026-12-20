package com.zifang.z.mcp.starter.mcp;

import com.zifang.util.json.JsonUtil;
import com.zifang.z.mcp.api.dto.ToolAnnotations;
import com.zifang.z.mcp.core.json.Wire;
import com.zifang.z.mcp.core.registry.McpRegistry;
import com.zifang.z.mcp.starter.mcp.define.McpToolException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.util.ReflectionUtils;

import java.io.Closeable;
import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.Reader;
import java.io.Writer;
import java.lang.reflect.Array;
import java.lang.reflect.GenericArrayType;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Parameter;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.lang.reflect.TypeVariable;
import java.lang.reflect.WildcardType;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.temporal.Temporal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 通用 client 自动暴露注册器：单例就绪后扫描容器里所有位于 {@code *.client*} 包下的
 * client bean，把其 public 方法逐个注册成 MCP 工具（{@code 域名_方法名}）。
 *
 * <p>与注解注册器（{@link McpToolAnnotationRegistrar}）的差别：
 * <ul>
 *   <li>自动扫描的产物形态不可控（存量 client 里有 listener/Consumer 参数、varargs、
 *       生命周期方法等），因此单个 bean / 单个方法注册失败一律 WARN 跳过，不阻断启动；</li>
 *   <li>支持多参数按参数名绑定（依赖编译期 {@code -parameters}），参数 schema 由反射签名生成；</li>
 *   <li>重名工具（含同名重载）自动加 {@code _2}/{@code _3} 后缀，已存在的工具直接跳过不覆盖。</li>
 * </ul>
 */
public class McpClientAutoExposeRegistrar implements SmartInitializingSingleton {

    private static final Logger log = LoggerFactory.getLogger(McpClientAutoExposeRegistrar.class);

    /** client 工具在注册表里的 server 分组名。 */
    public static final String SERVER_NAME = "client";

    /** 不暴露的生命周期/基础设施方法名。 */
    private static final Set<String> SKIP_METHODS = new LinkedHashSet<String>(java.util.Arrays.asList(
            "connect", "disconnect", "close", "start", "stop", "shutdown", "destroy",
            "init", "afterPropertiesSet", "finalize", "wait", "notify", "notifyAll",
            "getClass", "hashCode", "equals", "toString", "getConfig"));

    /** 非 client 实体的 bean 类名后缀（同包下的配置/连接池/工厂等）。 */
    private static final String[] SKIP_CLASS_SUFFIXES = {
            "Properties", "Config", "Configuration", "Pool", "Mapper", "Controller",
            "Factory", "AutoConfiguration", "Exception", "Handler", "Builder"
    };

    private static final String[] READONLY_PREFIXES = {
            "get", "list", "query", "find", "count", "exists", "is", "has", "info", "select",
            "search", "view", "status", "health", "ping", "keys", "ttl", "pttl", "strlen",
            "hlen", "llen", "scard", "zcard", "zscore", "zrank", "zrevrank", "zcount",
            "hget", "hkeys", "hvals", "hrandfield", "lindex", "lrange", "smembers",
            "sismember", "srandmember", "sinter", "sunion", "sdiff", "channels", "clientInfo",
            "subscriptions", "promptFragment", "approvalTicketDetail", "approvalTickets",
            "runtimeConfig", "listAgents", "listCodeRepos", "getCodeRepoDetail",
            "getCodeRepoTask", "getSecret", "listSecrets", "pollInbox", "getAllInstances",
            "selectInstances", "selectOneHealthyInstance", "getTerm", "listTerms",
            "listConcepts", "resolve"
    };

    /**
     * 未命中 {@code *.client*} 包规则、但作为中间件业务门面应暴露的已知门面白名单。
     *
     * <p>按「精确 FQCN + 包名 + 简单类名」三重匹配，避免同名类（或挪包后的同名类）被误暴露；
     * z-mcp-starter 不引入这些仓的编译依赖，只靠类名识别（运行时宿主 classpath 上有才命中）。
     */
    private static final Map<String, FacadeSpec> FACADE_WHITELIST =
            new LinkedHashMap<String, FacadeSpec>();

    static {
        whitelistFacade("com.zifang.z.oss.spring.template", "OssTemplate", "oss");
        whitelistFacade("com.zifang.z.mq.spring.template", "ZmqTemplate", "zmq");
        whitelistFacade("com.zifang.z.mq.client.producer", "DefaultMQProducer", "mq");
        whitelistFacade("com.zifang.z.search.core", "SearchEngine", "search");
        whitelistFacade("com.zifang.z.llm.gateway.core.service", "ChatGatewayService", "chat");
        whitelistFacade("com.zifang.z.llm.gateway.core.service", "EmbeddingService", "embedding");
        whitelistFacade("com.zifang.z.llm.gateway.core.service", "RerankService", "rerank");
        whitelistFacade("com.zifang.z.vector.core", "InMemoryVectorStore", "vector");
    }

    private static void whitelistFacade(String packageName, String simpleName, String domain) {
        String fqcn = packageName + "." + simpleName;
        FACADE_WHITELIST.put(fqcn, new FacadeSpec(packageName, simpleName, domain));
    }

    /** 门面白名单条目：包名/类名/领域名。 */
    static final class FacadeSpec {
        final String packageName;
        final String simpleName;
        final String domain;

        FacadeSpec(String packageName, String simpleName, String domain) {
            this.packageName = packageName;
            this.simpleName = simpleName;
            this.domain = domain;
        }
    }

    private final ConfigurableListableBeanFactory beanFactory;
    private final McpRegistry registry;
    private final boolean facadesEnabled;

    public McpClientAutoExposeRegistrar(ConfigurableListableBeanFactory beanFactory, McpRegistry registry) {
        this(beanFactory, registry, true);
    }

    public McpClientAutoExposeRegistrar(ConfigurableListableBeanFactory beanFactory, McpRegistry registry,
                                        boolean facadesEnabled) {
        this.beanFactory = beanFactory;
        this.registry = registry;
        this.facadesEnabled = facadesEnabled;
    }

    /** 门面白名单开关（{@code z.mcp.client-tools.facades-enabled}，默认 true）。 */
    public boolean isFacadesEnabled() {
        return facadesEnabled;
    }

    @Override
    public void afterSingletonsInstantiated() {
        int beans = 0;
        int tools = 0;
        for (String beanName : beanFactory.getBeanDefinitionNames()) {
            Class<?> declaredType;
            try {
                declaredType = beanFactory.getType(beanName);
            } catch (RuntimeException e) {
                continue;
            }
            Class<?> userType = userClass(declaredType);
            if (!isCandidate(userType)) {
                // @Bean 方法声明成接口时（如 z-vector 的 VectorStore vectorStore() 返回 InMemoryVectorStore），
                // declaredType 只是接口。此时查已创建的单例拿真实实现类再判一次（不主动触发 lazy bean 创建）。
                userType = actualSingletonType(beanName);
                if (userType == null || !isCandidate(userType)) {
                    continue;
                }
            }
            try {
                Object bean = beanFactory.getBean(beanName);
                if (bean == null) {
                    continue;
                }
                int registered = registerBean(bean);
                if (registered > 0) {
                    beans++;
                    tools += registered;
                }
            } catch (RuntimeException e) {
                log.warn("MCP client 自动暴露跳过 bean {} ({}): {}", beanName, userType, e.toString());
            }
        }
        if (tools > 0) {
            log.info("MCP client 自动暴露完成：clients={}, tools={}", beans, tools);
        }
    }

    private Class<?> actualSingletonType(String beanName) {
        Object singleton;
        try {
            singleton = beanFactory.getSingleton(beanName);
        } catch (RuntimeException e) {
            return null;
        }
        if (singleton == null) {
            return null;
        }
        Class<?> target = AopUtils.getTargetClass(singleton);
        return target == null ? userClass(singleton.getClass()) : target;
    }

    /** 注册一个 client bean 的全部可绑定 public 方法，返回成功注册的工具数。 */
    public int registerBean(Object bean) {
        Class<?> targetClass = AopUtils.getTargetClass(bean);
        if (targetClass == null) {
            targetClass = bean.getClass();
        }
        Class<?> apiType = resolveExposedType(targetClass);
        if (apiType == null || !isCandidate(apiType)) {
            return 0;
        }
        String domain = domainOf(apiType);
        if (domain.isEmpty()) {
            return 0;
        }
        int count = 0;
        Map<String, Integer> overloadSeq = new LinkedHashMap<String, Integer>();
        List<Method> candidates = new ArrayList<Method>(java.util.Arrays.asList(apiType.getMethods()));
        java.util.Collections.sort(candidates, new java.util.Comparator<Method>() {
            @Override
            public int compare(Method a, Method b) {
                int byName = a.getName().compareTo(b.getName());
                if (byName != 0) {
                    return byName;
                }
                return signature(a).compareTo(signature(b));
            }
        });
        for (Method method : candidates) {
            if (!isExposedMethod(method)) {
                continue;
            }
            String baseName = domain + "_" + method.getName();
            String toolName = nextAvailableName(baseName, overloadSeq);
            String schemaJson;
            try {
                schemaJson = buildInputSchema(method);
            } catch (RuntimeException e) {
                log.debug("MCP client 方法 {}#{} 跳过（参数不可绑定）: {}",
                        apiType.getSimpleName(), method.getName(), e.getMessage());
                continue;
            }
            try {
                ReflectionUtils.makeAccessible(method);
                final Object target = bean;
                final Method invocable = method;
                final String[] paramNames = parameterNames(method);
                boolean readOnly = isReadOnly(method.getName());
                registry.tool(toolName)
                        .title(apiType.getSimpleName() + "." + method.getName())
                        .server(SERVER_NAME)
                        .description(describe(apiType, method, paramNames))
                        .inputSchema(schemaJson)
                        .annotations(new ToolAnnotations(null, readOnly, !readOnly, readOnly, null))
                        .register(arguments -> invoke(target, invocable, paramNames, arguments));
                count++;
            } catch (RuntimeException e) {
                log.warn("MCP client 工具注册失败 {}#{} -> {}: {}",
                        apiType.getSimpleName(), method.getName(), toolName, e.toString());
            }
        }
        if (count > 0) {
            log.info("MCP client 自动暴露：{} -> domain={}, tools={}", apiType.getName(), domain, count);
        }
        return count;
    }

    // -------------------------------------------------------------- 候选判定 / 命名

    private static Class<?> userClass(Class<?> type) {
        if (type == null) {
            return null;
        }
        return org.springframework.util.ClassUtils.getUserClass(type);
    }

    /** 白名单门面判定：只认「精确 FQCN（包名 + 简单类名）」且开关打开。 */
    static FacadeSpec facadeOf(Class<?> type) {
        if (type == null || type.isAnnotation() || type.isEnum() || type.isPrimitive()
                || type.isInterface() || type.isArray()) {
            return null;
        }
        Package pkg = type.getPackage();
        String pkgName = pkg == null ? "" : pkg.getName();
        Class<?> topLevel = type;
        while (topLevel.getEnclosingClass() != null) {
            topLevel = topLevel.getEnclosingClass();
        }
        String simple = topLevel.getSimpleName();
        return FACADE_WHITELIST.get(pkgName + "." + simple);
    }

    /** 位于 client 包下的业务 client 类型。 */
    static boolean isClientCandidate(Class<?> type) {
        if (type == null || type.isAnnotation() || type.isEnum() || type.isPrimitive()) {
            return false;
        }
        String name = type.getName();
        if (name.startsWith("com.zifang.z.mcp.") || name.startsWith("java.") || name.startsWith("javax.")
                || name.startsWith("org.spring")) {
            return false;
        }
        Package pkg = type.getPackage();
        String pkgName = pkg == null ? "" : pkg.getName();
        boolean clientPackage = pkgName.endsWith(".client") || pkgName.contains(".client.");
        if (!clientPackage) {
            return false;
        }
        if (!(pkgName.startsWith("com.zifang.") || pkgName.startsWith("io.github.yuku123."))) {
            return false;
        }
        String simple = type.getSimpleName();
        for (String suffix : SKIP_CLASS_SUFFIXES) {
            if (simple.endsWith(suffix)) {
                return false;
            }
        }
        if (simple.endsWith("Client")) {
            return true;
        }
        if (type.isInterface()) {
            return simple.endsWith("Service") || simple.endsWith("Producer");
        }
        return hasClientInterface(type);
    }

    /** 实现类是否实现了 client 包下的 *Client / *Service / *Producer 接口（ZConfigServiceImpl 这类）。 */
    private static boolean hasClientInterface(Class<?> type) {
        for (Class<?> current = type; current != null && current != Object.class;
             current = current.getSuperclass()) {
            for (Class<?> iface : current.getInterfaces()) {
                if (iface.getName().startsWith("java.") || iface.getName().startsWith("org.spring")) {
                    continue;
                }
                String pkgName = iface.getPackage() == null ? "" : iface.getPackage().getName();
                boolean clientPackage = pkgName.endsWith(".client") || pkgName.contains(".client.");
                String simple = iface.getSimpleName();
                if (clientPackage && (simple.endsWith("Client") || simple.endsWith("Service")
                        || simple.endsWith("Producer"))) {
                    return true;
                }
                if (hasClientInterface(iface)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** 优先取实现类上的 client 接口（比 Remote* 实现类更稳定、注释更全）。 */
    private static Class<?> resolveApiType(Class<?> targetClass) {
        if (targetClass.isInterface()) {
            return targetClass;
        }
        Class<?> best = null;
        for (Class<?> iface : targetClass.getInterfaces()) {
            if (iface.getName().startsWith("java.") || iface.getName().startsWith("org.spring")) {
                continue;
            }
            if (isClientCandidate(iface) && (best == null || best.isAssignableFrom(iface))) {
                best = iface;
            }
        }
        if (best != null) {
            return best;
        }
        return targetClass;
    }

    /** 门面是否应暴露：开关打开 + 类命中白名单。供 afterSingletonsInstantiated 前置过滤。 */
    private boolean isFacadeCandidate(Class<?> type) {
        return facadesEnabled && facadeOf(type) != null;
    }

    private boolean isCandidate(Class<?> type) {
        return isClientCandidate(type) || isFacadeCandidate(type);
    }

    /** 解析实际暴露的 API 类型：门面白名单优先（按类本身，不抽接口）。 */
    private Class<?> resolveExposedType(Class<?> targetClass) {
        if (facadesEnabled && facadeOf(targetClass) != null) {
            return targetClass;
        }
        return resolveApiType(targetClass);
    }

    static String domainOf(Class<?> apiType) {
        FacadeSpec facade = facadeOf(apiType);
        if (facade != null) {
            return facade.domain;
        }
        String simple = apiType.getSimpleName();
        if (simple.startsWith("Remote") && simple.length() > "Remote".length()
                && Character.isUpperCase(simple.charAt("Remote".length()))) {
            simple = simple.substring("Remote".length());
        }
        if (simple.startsWith("Default") && simple.length() > "Default".length()
                && Character.isUpperCase(simple.charAt("Default".length()))) {
            simple = simple.substring("Default".length());
        }
        if (simple.startsWith("Z") && simple.length() > 1 && Character.isUpperCase(simple.charAt(1))) {
            simple = simple.substring(1);
        }
        for (String suffix : new String[]{"Client", "Service", "Producer"}) {
            if (simple.endsWith(suffix) && simple.length() > suffix.length()) {
                simple = simple.substring(0, simple.length() - suffix.length());
                break;
            }
        }
        return simple.toLowerCase(java.util.Locale.ROOT);
    }

    private String nextAvailableName(String baseName, Map<String, Integer> overloadSeq) {
        Integer seq = overloadSeq.get(baseName);
        String name = baseName;
        if (seq != null) {
            int next = seq.intValue() + 1;
            name = baseName + "_" + next;
            while (registry.hasTool(name)) {
                next++;
                name = baseName + "_" + next;
            }
            overloadSeq.put(baseName, Integer.valueOf(next));
            return name;
        }
        int next = 1;
        while (registry.hasTool(name)) {
            next++;
            name = baseName + "_" + next;
        }
        overloadSeq.put(baseName, Integer.valueOf(next));
        return name;
    }

    // -------------------------------------------------------------- 方法过滤

    private static boolean isExposedMethod(Method method) {
        if (!Modifier.isPublic(method.getModifiers())) {
            return false;
        }
        if (Modifier.isStatic(method.getModifiers())) {
            return false;
        }
        if (method.isSynthetic() || method.isBridge()) {
            return false;
        }
        if (method.getDeclaringClass() == Object.class) {
            return false;
        }
        if (!isBindableReturnType(method.getReturnType())) {
            return false;
        }
        return !SKIP_METHODS.contains(method.getName());
    }

    /** 返回流/资源句柄的方法无法表达成 JSON 结果（OssTemplate.getObject 返回 InputStream 等）。 */
    private static boolean isBindableReturnType(Class<?> returnType) {
        if (returnType == null || returnType == void.class || returnType == Void.class) {
            return true;
        }
        return !(InputStream.class.isAssignableFrom(returnType)
                || OutputStream.class.isAssignableFrom(returnType)
                || Reader.class.isAssignableFrom(returnType)
                || Writer.class.isAssignableFrom(returnType));
    }

    private static boolean isReadOnly(String methodName) {
        for (String prefix : READONLY_PREFIXES) {
            if (methodName.equals(prefix)) {
                return true;
            }
            if (methodName.startsWith(prefix) && methodName.length() > prefix.length()
                    && Character.isUpperCase(methodName.charAt(prefix.length()))) {
                return true;
            }
        }
        // queryState 这类没有 camel 边界的字面量
        return "queryState".equals(methodName) || "getStatus".equals(methodName);
    }

    private static String describe(Class<?> apiType, Method method, String[] paramNames) {
        StringBuilder sb = new StringBuilder();
        sb.append(apiType.getSimpleName()).append('.').append(method.getName());
        if (paramNames.length > 0) {
            sb.append('(');
            for (int i = 0; i < paramNames.length; i++) {
                if (i > 0) {
                    sb.append(", ");
                }
                sb.append(paramNames[i]);
            }
            sb.append(')');
        }
        sb.append(" — 自动暴露的 client 方法");
        return sb.toString();
    }

    private static String signature(Method method) {
        StringBuilder sb = new StringBuilder();
        for (Class<?> type : method.getParameterTypes()) {
            sb.append(type.getName()).append(',');
        }
        return sb.toString();
    }

    private static String[] parameterNames(Method method) {
        Parameter[] parameters = method.getParameters();
        String[] names = new String[parameters.length];
        Set<String> seen = new LinkedHashSet<String>();
        for (int i = 0; i < parameters.length; i++) {
            String raw = parameters[i].getName();
            if (raw == null || raw.isEmpty()) {
                raw = "arg" + i;
            }
            String name = raw;
            int n = 2;
            while (seen.contains(name)) {
                name = raw + "_" + n++;
            }
            seen.add(name);
            names[i] = name;
        }
        return names;
    }

    // -------------------------------------------------------------- inputSchema

    private static String buildInputSchema(Method method) {
        Parameter[] parameters = method.getParameters();
        Type[] genericTypes = method.getGenericParameterTypes();
        String[] names = parameterNames(method);
        Map<String, Object> properties = new LinkedHashMap<String, Object>();
        List<String> required = new ArrayList<String>();
        for (int i = 0; i < parameters.length; i++) {
            Type type = i < genericTypes.length ? genericTypes[i] : parameters[i].getParameterizedType();
            validateBindable(type, method);
            Map<String, Object> propSchema = schemaFor(type);
            properties.put(names[i], propSchema);
            required.add(names[i]);
        }
        Map<String, Object> schema = new LinkedHashMap<String, Object>();
        schema.put("type", "object");
        schema.put("properties", properties);
        if (!required.isEmpty()) {
            schema.put("required", required);
        }
        return Wire.write(schema);
    }

    private static void validateBindable(Type type, Method method) {
        Type resolved = unwrap(type);
        if (resolved instanceof Class) {
            Class<?> c = (Class<?>) resolved;
            if (c.isInterface()) {
                if (!(Collection.class.isAssignableFrom(c) || Map.class.isAssignableFrom(c)
                        || CharSequence.class.isAssignableFrom(c))) {
                    throw new IllegalArgumentException("接口参数不可绑定: " + c.getName());
                }
            }
            if (c == Class.class || Throwable.class.isAssignableFrom(c)) {
                throw new IllegalArgumentException("参数类型不可绑定: " + c.getName());
            }
            // 流式/资源/句柄类参数无法从 JSON 绑定：InputStream/OutputStream 是类不是接口，
            // 必须在这里显式拦截（Consumer/Runnable 等函数式接口走上面的 isInterface 分支）。
            if (InputStream.class.isAssignableFrom(c) || OutputStream.class.isAssignableFrom(c)
                    || Reader.class.isAssignableFrom(c) || Writer.class.isAssignableFrom(c)
                    || Closeable.class.isAssignableFrom(c) || AutoCloseable.class.isAssignableFrom(c)
                    || File.class.isAssignableFrom(c) || java.nio.file.Path.class.isAssignableFrom(c)
                    || Thread.class.isAssignableFrom(c) || ClassLoader.class.isAssignableFrom(c)
                    || Process.class.isAssignableFrom(c)) {
                throw new IllegalArgumentException("流/资源参数不可绑定: " + c.getName());
            }
            if (c.isArray() && (c.getComponentType() == byte.class || c.getComponentType() == Byte.class)) {
                throw new IllegalArgumentException("二进制参数不暴露: " + c.getName());
            }
        } else if (resolved instanceof ParameterizedType) {
            ParameterizedType pt = (ParameterizedType) resolved;
            validateBindable(pt.getRawType(), method);
            Type[] args = pt.getActualTypeArguments();
            if (args != null) {
                for (Type arg : args) {
                    validateBindable(arg, method);
                }
            }
        } else if (resolved instanceof GenericArrayType) {
            validateBindable(((GenericArrayType) resolved).getGenericComponentType(), method);
        } else {
            throw new IllegalArgumentException("无法解析的参数类型: " + type);
        }
    }

    private static Type unwrap(Type type) {
        Type current = type;
        while (current instanceof WildcardType) {
            Type[] upper = ((WildcardType) current).getUpperBounds();
            current = upper.length > 0 ? upper[0] : Object.class;
        }
        if (current instanceof TypeVariable) {
            Type[] bounds = ((TypeVariable<?>) current).getBounds();
            current = bounds.length > 0 ? bounds[0] : Object.class;
        }
        return current;
    }

    private static Map<String, Object> schemaFor(Type type) {
        Type resolved = unwrap(type);
        Map<String, Object> schema = new LinkedHashMap<String, Object>();
        if (resolved instanceof ParameterizedType) {
            ParameterizedType pt = (ParameterizedType) resolved;
            Type rawType = pt.getRawType();
            if (rawType instanceof Class && Collection.class.isAssignableFrom((Class<?>) rawType)) {
                schema.put("type", "array");
                Type[] args = pt.getActualTypeArguments();
                schema.put("items", args != null && args.length > 0 ? schemaFor(args[0]) : new LinkedHashMap<String, Object>());
                return schema;
            }
            if (rawType instanceof Class && Map.class.isAssignableFrom((Class<?>) rawType)) {
                schema.put("type", "object");
                return schema;
            }
            schema.put("type", "object");
            return schema;
        }
        if (resolved instanceof GenericArrayType) {
            schema.put("type", "array");
            schema.put("items", schemaFor(((GenericArrayType) resolved).getGenericComponentType()));
            return schema;
        }
        if (!(resolved instanceof Class)) {
            return schema;
        }
        Class<?> c = (Class<?>) resolved;
        if (c == Object.class) {
            return schema;
        }
        if (c == String.class || CharSequence.class.isAssignableFrom(c) || Temporal.class.isAssignableFrom(c)
                || java.util.Date.class.isAssignableFrom(c)) {
            schema.put("type", "string");
            return schema;
        }
        if (c == boolean.class || c == Boolean.class) {
            schema.put("type", "boolean");
            return schema;
        }
        if (c == int.class || c == Integer.class || c == long.class || c == Long.class
                || c == short.class || c == Short.class || c == byte.class || c == Byte.class
                || c == BigInteger.class) {
            schema.put("type", "integer");
            return schema;
        }
        if (c == float.class || c == Float.class || c == double.class || c == Double.class
                || c == BigDecimal.class || Number.class.isAssignableFrom(c)) {
            schema.put("type", "number");
            return schema;
        }
        if (c.isEnum()) {
            schema.put("type", "string");
            List<String> values = new ArrayList<String>();
            Object[] constants = c.getEnumConstants();
            if (constants != null) {
                for (Object constant : constants) {
                    values.add(((Enum<?>) constant).name());
                }
            }
            schema.put("enum", values);
            return schema;
        }
        if (c.isArray()) {
            schema.put("type", "array");
            schema.put("items", schemaFor(c.getComponentType()));
            return schema;
        }
        if (Collection.class.isAssignableFrom(c)) {
            schema.put("type", "array");
            schema.put("items", new LinkedHashMap<String, Object>());
            return schema;
        }
        if (Map.class.isAssignableFrom(c)) {
            schema.put("type", "object");
            return schema;
        }
        schema.put("type", "object");
        return schema;
    }

    // -------------------------------------------------------------- 参数绑定 / 调用

    private static Object invoke(Object bean, Method method, String[] paramNames,
                                 Map<String, Object> arguments) {
        Map<String, Object> args = arguments == null
                ? new LinkedHashMap<String, Object>() : arguments;
        Object[] params = bindArguments(method, paramNames, args);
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
            log.warn("MCP client 工具执行失败: {}.{}", bean.getClass().getSimpleName(), method.getName(), cause);
            throw new McpToolException("工具执行失败");
        } catch (IllegalAccessException e) {
            log.warn("MCP client 工具不可访问: {}", method.getName(), e);
            throw new McpToolException("工具执行失败");
        }
    }

    private static Object[] bindArguments(Method method, String[] paramNames, Map<String, Object> arguments) {
        Type[] genericTypes = method.getGenericParameterTypes();
        Class<?>[] rawTypes = method.getParameterTypes();
        Object[] params = new Object[rawTypes.length];
        for (int i = 0; i < rawTypes.length; i++) {
            String name = paramNames[i];
            Object raw = arguments.get(name);
            if (raw == null) {
                if (rawTypes[i].isPrimitive()) {
                    throw new McpToolException("缺少必填参数：" + name);
                }
                params[i] = null;
                continue;
            }
            Type targetType = i < genericTypes.length ? genericTypes[i] : rawTypes[i];
            try {
                params[i] = bindValue(raw, targetType);
            } catch (McpToolException e) {
                throw e;
            } catch (RuntimeException e) {
                throw new McpToolException("工具参数绑定失败：" + name + " — " + e.getMessage());
            }
        }
        return params;
    }

    private static Object bindValue(Object raw, Type type) {
        Type resolved = unwrap(type);
        if (resolved instanceof GenericArrayType) {
            return bindValue(raw, Array.newInstance(
                    rawClass(((GenericArrayType) resolved).getGenericComponentType()), 0).getClass());
        }
        if (resolved instanceof ParameterizedType) {
            ParameterizedType pt = (ParameterizedType) resolved;
            Type rawType = pt.getRawType();
            if (!(rawType instanceof Class)) {
                return raw;
            }
            Class<?> rawC = (Class<?>) rawType;
            Type[] typeArgs = pt.getActualTypeArguments();
            if (Collection.class.isAssignableFrom(rawC)) {
                if (!(raw instanceof Collection) && !raw.getClass().isArray()) {
                    throw new McpToolException("参数应为数组：" + raw.getClass().getSimpleName());
                }
                Collection<Object> out;
                if (Set.class.isAssignableFrom(rawC)) {
                    out = new LinkedHashSet<Object>();
                } else if (java.util.Queue.class.isAssignableFrom(rawC)) {
                    out = new java.util.LinkedList<Object>();
                } else {
                    out = new ArrayList<Object>();
                }
                Type elemType = typeArgs != null && typeArgs.length > 0 ? typeArgs[0] : Object.class;
                if (raw instanceof Collection) {
                    for (Object item : (Collection<?>) raw) {
                        out.add(bindValue(item, elemType));
                    }
                } else {
                    int len = Array.getLength(raw);
                    for (int i = 0; i < len; i++) {
                        out.add(bindValue(Array.get(raw, i), elemType));
                    }
                }
                return out;
            }
            if (Map.class.isAssignableFrom(rawC)) {
                if (!(raw instanceof Map)) {
                    throw new McpToolException("参数应为对象：" + raw.getClass().getSimpleName());
                }
                Type keyType = typeArgs != null && typeArgs.length > 0 ? typeArgs[0] : String.class;
                Type valType = typeArgs != null && typeArgs.length > 1 ? typeArgs[1] : Object.class;
                Map<Object, Object> out = new LinkedHashMap<Object, Object>();
                for (Map.Entry<?, ?> entry : ((Map<?, ?>) raw).entrySet()) {
                    Object key = bindValue(String.valueOf(entry.getKey()), keyType);
                    out.put(key, bindValue(entry.getValue(), valType));
                }
                return out;
            }
            return JsonUtil.fromJson(Wire.write(raw), rawC);
        }
        if (!(resolved instanceof Class)) {
            return raw;
        }
        Class<?> c = (Class<?>) resolved;
        if (c == Object.class) {
            return Wire.toPlain(raw);
        }
        if (Map.class.isAssignableFrom(c)) {
            if (raw instanceof Map) {
                return raw;
            }
            Map<String, Object> converted = Wire.toMap(raw);
            if (converted == null) {
                throw new McpToolException("参数应为对象：" + raw.getClass().getSimpleName());
            }
            return converted;
        }
        if (Collection.class.isAssignableFrom(c)) {
            if (!(raw instanceof Collection)) {
                throw new McpToolException("参数应为数组：" + raw.getClass().getSimpleName());
            }
            if (Set.class.isAssignableFrom(c)) {
                return new LinkedHashSet<Object>((Collection<?>) raw);
            }
            if (!(raw instanceof List)) {
                return new ArrayList<Object>((Collection<?>) raw);
            }
            return raw;
        }
        if (c.isArray()) {
            return JsonUtil.fromJson(Wire.write(raw), c);
        }
        return JsonUtil.fromJson(Wire.write(raw), c);
    }

    private static Class<?> rawClass(Type type) {
        Type resolved = unwrap(type);
        if (resolved instanceof Class) {
            return (Class<?>) resolved;
        }
        if (resolved instanceof ParameterizedType && ((ParameterizedType) resolved).getRawType() instanceof Class) {
            return (Class<?>) ((ParameterizedType) resolved).getRawType();
        }
        if (resolved instanceof GenericArrayType) {
            return Array.newInstance(rawClass(((GenericArrayType) resolved).getGenericComponentType()), 0).getClass();
        }
        return Object.class;
    }

    /** 结果规整：与注解注册器保持一致（JSON 原生类型直传，其余 POJO 转 JSON 树）。 */
    private static Object normalize(Object result) {
        if (result == null || result instanceof String || result instanceof Number
                || result instanceof Boolean || result instanceof Map || result instanceof List) {
            return result;
        }
        return JsonUtil.parse(JsonUtil.toJson(result));
    }
}
