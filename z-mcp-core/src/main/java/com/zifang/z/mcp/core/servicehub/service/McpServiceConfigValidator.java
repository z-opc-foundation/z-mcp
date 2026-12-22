package com.zifang.z.mcp.core.servicehub.service;

import com.zifang.util.core.lang.StringUtil;
import com.zifang.z.mcp.core.servicehub.ServiceHubException;
import com.zifang.z.mcp.core.servicehub.ServiceHubStatusCode;
import com.zifang.z.mcp.core.servicehub.executor.McpUpstreamExecutor;
import com.zifang.z.mcp.core.servicehub.security.McpEgressGuard;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * MCP 服务配置静态校验：编码/名称/基址/工具定义/占位引用，全部只依赖传入值。
 * 工具名查重（跨服务与注册表）需要数据面，归 McpServiceHubService。
 *
 * <p>草稿保存宽松（工具字段可缺省，填了才校验格式；占位引用留待发布），
 * 发布前全量复检（validateConfig）：工具名/描述/schema/method/path 必填，
 * 入参占位 {名字} 必须命中 schema 路径，出栈引用 ${名字} 必须命中 schema 路径或注入源名。
 * 上游基址静态过 {@link McpEgressGuard}（域名白名单在运行时另判）。
 */
public final class McpServiceConfigValidator {

    private static final Pattern CODE = Pattern.compile("^[A-Za-z][A-Za-z0-9_-]{1,63}$");
    private static final Pattern TOOL_NAME = Pattern.compile("^[A-Za-z][A-Za-z0-9_-]{0,63}$");
    private static final Set<String> METHODS =
            new HashSet<String>(java.util.Arrays.asList("GET", "POST", "PUT", "DELETE"));

    private McpServiceConfigValidator() {
    }

    /** 服务编码格式校验：客户端表单即时提示与保存/复制共用同一口径。 */
    public static void validateCode(String code) {
        if (code == null || !CODE.matcher(code).matches()) {
            fail("编码须为字母开头的字母数字/中划线/下划线，长度 2-64");
        }
    }

    /** 草稿保存校验：服务级必填，工具允许缺项暂存（可解析、填写项格式合法即可），发布时全量复检。 */
    public static void validateService(String code, String name, String description,
                                       String baseUrl, List<Map<String, Object>> tools) {
        validateCode(code);
        if (name == null || name.trim().isEmpty() || name.length() > 100) {
            fail("名称必填且不超过 100 字");
        }
        if (description != null && description.length() > 2000) {
            fail("说明不超过 2000 字");
        }
        validateBaseUrl(baseUrl);
        if (tools == null || tools.isEmpty()) {
            fail("至少配置一个工具");
        }
        Set<String> names = new HashSet<String>();
        for (Map<String, Object> tool : tools) {
            validateDraftTool(tool, names);
        }
    }

    /** 上游基址：http(s) URL 且不得指向本机/内网/元数据等受限地址（域名白名单在运行时另判）。 */
    private static void validateBaseUrl(String baseUrl) {
        if (baseUrl == null || baseUrl.trim().isEmpty()) {
            fail("上游基址须为 http(s) URL");
        }
        try {
            McpEgressGuard.validateUrl(baseUrl.trim(), Collections.<String>emptyList());
        } catch (IllegalArgumentException e) {
            fail("上游基址不合法：" + e.getMessage());
        }
    }

    /** 草稿工具宽松校验：字段可缺省，填了才校验格式；占位引用留待发布校验。 */
    private static void validateDraftTool(Map<String, Object> tool, Set<String> names) {
        if (tool == null) {
            fail("工具定义必须是 JSON 对象");
        }
        String name = text(tool.get("name"));
        name = name == null ? "" : name.trim();
        if (!name.isEmpty()) {
            if (!TOOL_NAME.matcher(name).matches()) {
                fail("工具名须为字母开头的字母数字/中划线/下划线，长度 1-64: " + name);
            }
            if (!names.add(name)) {
                fail("工具名重复: " + name);
            }
        }
        String description = text(tool.get("description"));
        if (description != null && description.length() > 2000) {
            fail("工具描述不超过 2000 字: " + name);
        }
        String method = StringUtil.trimToEmpty(text(tool.get("method"))).toUpperCase();
        if (!method.isEmpty() && !METHODS.contains(method)) {
            fail("请求方法仅支持 GET/POST/PUT/DELETE: " + name);
        }
        String path = text(tool.get("path"));
        if (path != null && !path.isEmpty() && (!path.startsWith("/") || path.length() > 2000)) {
            fail("请求路径须以 / 开头且不超过 2000 字: " + name);
        }
        requireStringMap(tool.get("query"), name, "query");
        requireStringMap(tool.get("headers"), name, "headers");
    }

    /** 发布前复检整份配置 JSON（草稿可能被并行改动），结构与保存校验同口径。 */
    public static void validateConfig(Map<String, Object> config) {
        validateConfig(config, Collections.<String>emptyList());
    }

    /** injectNames=出栈身份注入源名（AK 头名/cookie/session），报文 ${名字} 允许引用。 */
    public static void validateConfig(Map<String, Object> config, List<String> injectNames) {
        if (config == null) {
            fail("配置必须是 JSON 对象");
        }
        String baseUrl = StringUtil.trim(text(config.get("baseUrl")));
        validateBaseUrl(baseUrl);
        Object tools = config.get("tools");
        if (!(tools instanceof List) || ((List<?>) tools).isEmpty()) {
            fail("至少配置一个工具");
        }
        Set<String> names = new HashSet<String>();
        for (Object item : (List<?>) tools) {
            if (!(item instanceof Map)) {
                fail("工具定义必须是 JSON 对象");
            }
            validateTool(castMap(item), names, injectNames == null
                    ? Collections.<String>emptyList() : injectNames);
        }
    }

    private static void validateTool(Map<String, Object> tool, Set<String> names,
                                     List<String> injectNames) {
        String name = text(tool.get("name"));
        if (name == null || !TOOL_NAME.matcher(name).matches()) {
            fail("工具名须为字母开头的字母数字/中划线/下划线，长度 1-64: " + name);
        }
        if (!names.add(name)) {
            fail("工具名重复: " + name);
        }
        String description = text(tool.get("description"));
        if (description == null || description.trim().isEmpty() || description.length() > 2000) {
            fail("工具描述必填且不超过 2000 字: " + name);
        }
        Object schema = tool.get("schema");
        if (!(schema instanceof Map)) {
            fail("工具参数定义必须是 JSON Schema object: " + name);
        }
        Map<String, Object> schemaMap = castMap(schema);
        if (schemaMap.containsKey("type")
                && !"object".equals(String.valueOf(schemaMap.get("type")))) {
            fail("工具参数定义必须是 JSON Schema object: " + name);
        }
        if (schemaMap.containsKey("properties") && !(schemaMap.get("properties") instanceof Map)) {
            fail("工具参数定义不合法: " + name + "：properties 必须是对象");
        }
        String method = text(tool.get("method"));
        if (method == null || !METHODS.contains(method.trim().toUpperCase())) {
            fail("请求方法仅支持 GET/POST/PUT/DELETE: " + name);
        }
        String path = text(tool.get("path"));
        if (path == null || !path.startsWith("/") || path.length() > 2000) {
            fail("请求路径必填、以 / 开头且不超过 2000 字: " + name);
        }
        requireStringMap(tool.get("query"), name, "query");
        requireStringMap(tool.get("headers"), name, "headers");
        checkReferences(tool, name, injectNames);
    }

    private static void requireStringMap(Object node, String tool, String what) {
        if (node == null) {
            return;
        }
        if (!(node instanceof Map)) {
            fail(what + " 必须是字符串到字符串的映射: " + tool);
        }
        for (Map.Entry<?, ?> field : ((Map<?, ?>) node).entrySet()) {
            if (!(field.getValue() instanceof String)) {
                fail(what + " 的值必须是文本: " + tool);
            }
        }
    }

    /** 模板引用的 {入参} 必须在参数 schema 路径中；${出栈引用} 还允许命中注入源名。 */
    private static void checkReferences(Map<String, Object> tool, String name,
                                        List<String> injectNames) {
        Set<String> paths = schemaPaths(tool.get("schema"));
        for (String placeholder : McpUpstreamExecutor.placeholders(tool)) {
            if (!paths.contains(placeholder)) {
                fail("占位 {" + placeholder + "} 未在参数定义中: " + name);
            }
        }
        for (String ref : McpUpstreamExecutor.injectRefs(tool)) {
            if (!paths.contains(ref) && !injectNames.contains(ref)) {
                fail("占位 ${" + ref + "} 未在入参中定义，也未在出栈 parameters 中声明: " + name);
            }
        }
    }

    /** 参数 schema 的全部点号路径；object 且有 properties 的递归展开，其余为叶子。 */
    public static Set<String> schemaPaths(Object schema) {
        Set<String> paths = new HashSet<String>();
        if (schema instanceof Map) {
            collect(((Map<?, ?>) schema).get("properties"), "", paths);
        }
        return paths;
    }

    private static void collect(Object properties, String prefix, Set<String> paths) {
        if (!(properties instanceof Map)) {
            return;
        }
        for (Map.Entry<?, ?> field : ((Map<?, ?>) properties).entrySet()) {
            String path = prefix.isEmpty() ? String.valueOf(field.getKey())
                    : prefix + "." + field.getKey();
            Object node = field.getValue();
            if (node instanceof Map
                    && "object".equals(String.valueOf(((Map<?, ?>) node).get("type")))
                    && ((Map<?, ?>) node).get("properties") instanceof Map) {
                paths.add(path);
                collect(((Map<?, ?>) node).get("properties"), path, paths);
            } else {
                paths.add(path);
            }
        }
    }

    private static String text(Object value) {
        return value instanceof String ? (String) value : null;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> castMap(Object node) {
        return (Map<String, Object>) node;
    }

    private static void fail(String detail) {
        throw new ServiceHubException(ServiceHubStatusCode.CONFIG_INVALID.getCode(), detail);
    }
}
