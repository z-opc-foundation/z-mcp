package com.zifang.z.mcp.core.servicehub.service;

import com.zifang.z.mcp.core.servicehub.ServiceHubException;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 服务定义域配置校验器：合法配置通过；非法 code/baseUrl/工具名单/非 object schema/
 * method 越界/路径/占位引用各拒绝。口径与 future-brain McpServiceConfigValidator 一致。
 */
class McpServiceConfigValidatorTest {

    private static Map<String, Object> map(Object... kv) {
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            out.put((String) kv[i], kv[i + 1]);
        }
        return out;
    }

    private static Map<String, Object> tool(String name, String method, String path) {
        Map<String, Object> tool = new LinkedHashMap<String, Object>();
        tool.put("name", name);
        tool.put("description", "说明");
        tool.put("schema", map("type", "object"));
        tool.put("method", method);
        tool.put("path", path);
        return tool;
    }

    private static List<Map<String, Object>> tools(Map<String, Object>... items) {
        List<Map<String, Object>> out = new ArrayList<Map<String, Object>>();
        for (Map<String, Object> item : items) {
            out.add(item);
        }
        return out;
    }

    private static void assertInvalid(String detailFragment, Runnable call) {
        ServiceHubException e = assertThrows(ServiceHubException.class, call::run);
        assertEquals(54005, e.getCode());
        assertTrue(e.getMessage().contains(detailFragment),
                "期望文案包含「" + detailFragment + "」，实际：" + e.getMessage());
    }

    @Test
    void validServicePasses() {
        Map<String, Object> tool = tool("t1", "GET", "/x/{id}");
        tool.put("schema", map("type", "object",
                "properties", map("id", map("type", "string"))));
        McpServiceConfigValidator.validateService("svc_1", "服务一", "说明",
                "https://api.example.com", tools(tool));
    }

    @Test
    void rejectsIllegalCode() {
        assertInvalid("编码须为字母开头", () -> McpServiceConfigValidator.validateService(
                "1svc", "服务", null, "http://a.com", tools(tool("t1", "GET", "/x"))));
        assertInvalid("编码须为字母开头", () -> McpServiceConfigValidator.validateService(
                "a", "服务", null, "http://a.com", tools(tool("t1", "GET", "/x"))));
    }

    @Test
    void rejectsBlankNameAndOverlongDescription() {
        assertInvalid("名称必填", () -> McpServiceConfigValidator.validateService(
                "svc", "  ", null, "http://a.com", tools(tool("t1", "GET", "/x"))));
        assertInvalid("说明不超过", () -> McpServiceConfigValidator.validateService(
                "svc", "服务", repeat(2001), "http://a.com", tools(tool("t1", "GET", "/x"))));
    }

    @Test
    void rejectsIllegalBaseUrl() {
        assertInvalid("上游基址不合法", () -> McpServiceConfigValidator.validateService(
                "svc", "服务", null, "ftp://a.com", tools(tool("t1", "GET", "/x"))));
        assertInvalid("上游基址须为 http(s) URL", () -> McpServiceConfigValidator.validateService(
                "svc", "服务", null, null, tools(tool("t1", "GET", "/x"))));
    }

    @Test
    void rejectsEmptyTools() {
        assertInvalid("至少配置一个工具", () -> McpServiceConfigValidator.validateService(
                "svc", "服务", null, "http://a.com", new ArrayList<Map<String, Object>>()));
    }

    @Test
    void rejectsDuplicateToolNames() {
        assertInvalid("工具名重复", () -> McpServiceConfigValidator.validateService(
                "svc", "服务", null, "http://a.com",
                tools(tool("t1", "GET", "/x"), tool("t1", "POST", "/y"))));
    }

    @Test
    void rejectsNonObjectSchemaOnPublish() {
        Map<String, Object> bad = tool("t1", "GET", "/x");
        bad.put("schema", "string");
        assertInvalid("工具参数定义必须是 JSON Schema object",
                () -> McpServiceConfigValidator.validateConfig(map("baseUrl", "http://a.com",
                        "tools", tools(bad))));
        Map<String, Object> scalarRoot = tool("t2", "GET", "/x");
        scalarRoot.put("schema", map("type", "string"));
        assertInvalid("工具参数定义必须是 JSON Schema object",
                () -> McpServiceConfigValidator.validateConfig(map("baseUrl", "http://a.com",
                        "tools", tools(scalarRoot))));
    }

    @Test
    void rejectsOutOfRangeMethod() {
        assertInvalid("请求方法仅支持 GET/POST/PUT/DELETE", () -> McpServiceConfigValidator.validateService(
                "svc", "服务", null, "http://a.com", tools(tool("t1", "PATCH", "/x"))));
    }

    @Test
    void rejectsIllegalPath() {
        assertInvalid("请求路径须以 / 开头", () -> McpServiceConfigValidator.validateService(
                "svc", "服务", null, "http://a.com", tools(tool("t1", "GET", "x"))));
        assertInvalid("请求路径必填、以 / 开头", () -> McpServiceConfigValidator.validateConfig(
                map("baseUrl", "http://a.com",
                        "tools", tools(tool("t1", "GET", "x")))));
    }

    @Test
    void rejectsPlaceholderOutsideSchema() {
        Map<String, Object> tool = tool("t1", "GET", "/x/{id}");
        assertInvalid("占位 {id} 未在参数定义中", () -> McpServiceConfigValidator.validateConfig(
                map("baseUrl", "http://a.com", "tools", tools(tool))));
        // 嵌套路径命中：{page.size} 是 schema 里的合法点号路径
        Map<String, Object> nestedOk = tool("t3", "GET", "/x");
        nestedOk.put("schema", map("type", "object", "properties",
                map("page", map("type", "object", "properties",
                        map("size", map("type", "integer"))))));
        nestedOk.put("query", map("size", "{page.size}"));
        McpServiceConfigValidator.validateConfig(map("baseUrl", "http://a.com",
                "tools", tools(nestedOk)));
        // 嵌套路径未命中
        Map<String, Object> nestedBad = tool("t4", "GET", "/x");
        nestedBad.put("schema", map("type", "object", "properties",
                map("page", map("type", "object", "properties",
                        map("size", map("type", "integer"))))));
        nestedBad.put("query", map("q", "{page.missing}"));
        assertInvalid("占位 {page.missing} 未在参数定义中", () -> McpServiceConfigValidator.validateConfig(
                map("baseUrl", "http://a.com", "tools", tools(nestedBad))));
    }

    @Test
    void headReferenceAllowedWhenInjected() {
        Map<String, Object> tool = tool("t1", "GET", "/x");
        tool.put("headers", map("Authorization", "${X-Z-AK}"));
        assertInvalid("占位 ${X-Z-AK} 未在入参中定义",
                () -> McpServiceConfigValidator.validateConfig(map("baseUrl", "http://a.com",
                        "tools", tools(tool))));
        McpServiceConfigValidator.validateConfig(map("baseUrl", "http://a.com",
                "tools", tools(tool)), java.util.Collections.singletonList("X-Z-AK"));
    }

    @Test
    void rejectsNonTextualQueryValues() {
        Map<String, Object> tool = tool("t1", "GET", "/x");
        tool.put("query", map("n", 1));
        assertInvalid("query 的值必须是文本", () -> McpServiceConfigValidator.validateService(
                "svc", "服务", null, "http://a.com", tools(tool)));
    }

    @Test
    void validateConfigChecksFlatShape() {
        Map<String, Object> config = map("baseUrl", "http://a.com",
                "tools", tools(tool("t1", "GET", "/x")));
        McpServiceConfigValidator.validateConfig(config);
        assertInvalid("上游基址须为 http(s) URL", () ->
                McpServiceConfigValidator.validateConfig(map("tools", tools(tool("t1", "GET", "/x")))));
        assertInvalid("至少配置一个工具", () ->
                McpServiceConfigValidator.validateConfig(map("baseUrl", "http://a.com")));
        assertInvalid("配置必须是 JSON 对象", () -> McpServiceConfigValidator.validateConfig(null));
    }

    private static String repeat(int n) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < n; i++) {
            out.append("字");
        }
        return out.toString();
    }
}
