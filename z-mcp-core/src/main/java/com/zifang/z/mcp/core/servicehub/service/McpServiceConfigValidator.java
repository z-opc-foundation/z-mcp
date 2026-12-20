package com.zifang.z.mcp.core.servicehub.service;

import com.zifang.z.mcp.core.servicehub.ServiceHubException;
import com.zifang.util.core.lang.StringUtil;
import com.zifang.z.mcp.core.servicehub.ServiceHubStatusCode;
import com.zifang.z.mcp.core.servicehub.executor.McpUpstreamExecutor;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * MCP 服务配置静态校验（future-brain McpServiceConfigValidator 的移植）：
 * 编码/名称/基址/工具定义/占位引用，全部只依赖传入值。
 * 工具名查重（跨服务与注册表）需要数据面，归 McpServiceHubService。
 *
 * <p>配置取新扁平形态 {@code {baseUrl, tools:[{name,description,schema,method,path,
 * query,headers,body}]}}；FB 的 {@code upstream.baseUrl}/{@code http.*} 嵌套由本域只写
 * 新形态取代。schema 结构校验比 FB 少一层 {@code McpJsonSchema.checkSchema} 深检
 * （z-mcp 侧没有 schema 文档校验器，只有实例校验器 JsonSchemaValidator），以
 * "object 根 + properties 必须是对象"的结构闸代之。
 */
public final class McpServiceConfigValidator {

    private static final Pattern CODE = Pattern.compile("^[A-Za-z][A-Za-z0-9_-]{1,63}$");
    private static final Pattern TOOL_NAME = Pattern.compile("^[A-Za-z][A-Za-z0-9_-]{0,63}$");
    private static final Pattern BASE_URL = Pattern.compile("^https?://[^\\s/$.?#][^\\s]*$");
    private static final Set<String> METHODS =
            new HashSet<String>(java.util.Arrays.asList("GET", "POST", "PUT", "DELETE"));

    private McpServiceConfigValidator() {
    }

    /** 保存入参校验：tools 是请求体里的原始 Map 列表。 */
    public static void validateService(String code, String name, String description,
                                       String baseUrl, List<Map<String, Object>> tools) {
        if (code == null || !CODE.matcher(code).matches()) {
            fail("编码须为字母开头的字母数字/中划线/下划线，长度 2-64");
        }
        if (name == null || name.trim().isEmpty() || name.length() > 100) {
            fail("名称必填且不超过 100 字");
        }
        if (description != null && description.length() > 2000) {
            fail("说明不超过 2000 字");
        }
        if (baseUrl == null || !BASE_URL.matcher(baseUrl.trim()).matches()) {
            fail("上游基址须为 http(s) URL");
        }
        if (tools == null || tools.isEmpty()) {
            fail("至少配置一个工具");
        }
        Set<String> names = new HashSet<String>();
        for (Map<String, Object> tool : tools) {
            validateTool(tool, names);
        }
    }

    /** 发布前复检整份配置 JSON（草稿可能被并行改动），结构与保存校验同口径。 */
    public static void validateConfig(Map<String, Object> config) {
        if (config == null) {
            fail("配置必须是 JSON 对象");
        }
        Object baseUrlValue = config.get("baseUrl");
        String baseUrl = StringUtil.trim(StringUtil.toString(baseUrlValue));
        Object tools = config.get("tools");
        if (baseUrl == null || baseUrl.isEmpty() || !BASE_URL.matcher(baseUrl).matches()) {
            fail("上游基址须为 http(s) URL");
        }
        if (!(tools instanceof List) || ((List<?>) tools).isEmpty()) {
            fail("至少配置一个工具");
        }
        Set<String> names = new HashSet<String>();
        for (Object item : (List<?>) tools) {
            if (!(item instanceof Map)) {
                fail("工具定义必须是 JSON 对象");
            }
            validateTool(castMap(item), names);
        }
    }

    private static void validateTool(Map<String, Object> tool, Set<String> names) {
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
        checkPlaceholders(tool, name);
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

    /** 模板里引用的每个 {占位} 必须在参数 schema 的属性路径中。 */
    private static void checkPlaceholders(Map<String, Object> tool, String name) {
        Set<String> paths = schemaPaths(tool.get("schema"));
        for (String placeholder : McpUpstreamExecutor.placeholders(tool)) {
            if (!paths.contains(placeholder)) {
                fail("占位 {" + placeholder + "} 未在参数定义中: " + name);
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
            paths.add(path);
            if (node instanceof Map
                    && "object".equals(String.valueOf(((Map<?, ?>) node).get("type")))
                    && ((Map<?, ?>) node).get("properties") instanceof Map) {
                collect(((Map<?, ?>) node).get("properties"), path, paths);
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
