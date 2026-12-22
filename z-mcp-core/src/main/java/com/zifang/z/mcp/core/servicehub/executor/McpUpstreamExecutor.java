package com.zifang.z.mcp.core.servicehub.executor;

import com.zifang.z.mcp.core.json.Wire;
import com.zifang.z.mcp.core.servicehub.ServiceHubProperties;
import com.zifang.z.mcp.core.servicehub.security.McpEgressGuard;
import com.zifang.util.core.lang.StringUtil;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 上游 HTTP 执行器：按工具模板拼装请求，占位可落在 path/query/header/body 任意层——
 * 入参写 {点号路径}，出栈身份写 ${名字}（鉴权装配层已并入参数，同名时身份值优先）；
 * 整串占位按参数原始类型替换（对象/数组保持结构），混排占位按文本展开。
 * 鉴权头由调用方装配后传入，晚于工具头写入以覆盖同名头；凭据值不进错误文案与返回对象。
 *
 * <p>配置取扁平形态 {baseUrl, tools:[{...,method,path,...}]}；出站地址在发请求前
 * 过 {@link McpEgressGuard} 运行时校验，且禁止跟随重定向（防 SSRF 绕白名单）。
 */
public class McpUpstreamExecutor {

    /** 入参占位 {名字}；前面是 $ 的 ${名字} 属于出栈身份引用，不算入参。 */
    static final Pattern PLACEHOLDER = Pattern.compile("(?<!\\$)\\{([A-Za-z0-9_.\\-]+)\\}");

    /** 出栈身份引用 ${名字}，由鉴权装配层解析取值（AK 头名 / cookie / session）。 */
    static final Pattern INJECT_REF = Pattern.compile("\\$\\{([A-Za-z0-9_.\\-]+)\\}");

    /** 替换阶段两类引用统一匹配。 */
    private static final Pattern REFERENCE = Pattern.compile("\\$?\\{([A-Za-z0-9_.\\-]+)\\}");

    private final ServiceHubProperties properties;
    private final McpEgressGuard egressGuard;

    public McpUpstreamExecutor(ServiceHubProperties properties) {
        this.properties = properties;
        this.egressGuard = new McpEgressGuard(properties);
    }

    /** 目标地址安全校验（供连接测试在握手前给出明确拒绝原因）。 */
    public void validateEgress(String url) {
        egressGuard.validateRuntime(url);
    }

    /**
     * 单工具执行（历史签名）：cookie 以 Cookie 头注入；保留给既有调用方与测试。
     */
    public UpstreamResult exchange(Map<String, Object> service, Map<String, Object> tool,
                                   Map<String, Object> arguments, String cookie) throws IOException {
        Map<String, String> headers = new LinkedHashMap<String, String>();
        if (cookie != null && !cookie.isEmpty()) {
            headers.put("Cookie", cookie);
        }
        return exchange(service, tool, arguments, headers);
    }

    /**
     * 单工具执行：service 为整份配置（baseUrl+tools），tool 为其中一条工具定义；
     * authHeaders 为上游鉴权请求头（Cookie / AK 等，由 McpUpstreamAuth 装配），可空。
     */
    public UpstreamResult exchange(Map<String, Object> service, Map<String, Object> tool,
                                   Map<String, Object> arguments,
                                   Map<String, String> authHeaders) throws IOException {
        String baseUrl = text(service == null ? null : service.get("baseUrl"), "").trim();
        while (baseUrl.endsWith("/")) {
            baseUrl = baseUrl.substring(0, baseUrl.length() - 1);
        }
        String method = text(tool == null ? null : tool.get("method"), "GET").trim().toUpperCase();
        String path = substituteText(text(tool == null ? null : tool.get("path"), "/"),
                arguments, true);
        if (!path.startsWith("/")) {
            path = "/" + path;
        }
        StringBuilder url = new StringBuilder(baseUrl).append(path);
        String query = buildQuery(map(tool == null ? null : tool.get("query")), arguments);
        if (!query.isEmpty()) {
            url.append('?').append(query);
        }

        String target = url.toString();
        egressGuard.validateRuntime(target);
        HttpURLConnection connection = (HttpURLConnection) new URL(target).openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setRequestMethod(method);
        connection.setConnectTimeout(properties.getUpstreamConnectTimeoutMillis());
        connection.setReadTimeout(properties.getUpstreamReadTimeoutMillis());
        applyHeaders(connection, map(tool == null ? null : tool.get("headers")), arguments);
        byte[] payload = buildBody(tool == null ? null : tool.get("body"), arguments, connection);
        if (authHeaders != null) {
            for (Map.Entry<String, String> header : authHeaders.entrySet()) {
                if (header.getKey() != null && !header.getKey().isEmpty()
                        && header.getValue() != null && !header.getValue().isEmpty()) {
                    connection.setRequestProperty(header.getKey(), header.getValue());
                }
            }
        }
        connection.setDoOutput(payload != null);
        if (payload != null) {
            OutputStream out = connection.getOutputStream();
            try {
                out.write(payload);
            } finally {
                out.close();
            }
        }
        return readResponse(connection);
    }

    /** 直发 JSON POST：连接测试等不改模板的场景复用同一套超时与截断策略。 */
    public UpstreamResult postJson(String url, Map<String, String> headers, byte[] payload)
            throws IOException {
        egressGuard.validateRuntime(url);
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setRequestMethod("POST");
        connection.setConnectTimeout(properties.getUpstreamConnectTimeoutMillis());
        connection.setReadTimeout(properties.getUpstreamReadTimeoutMillis());
        connection.setRequestProperty("Content-Type", "application/json");
        connection.setRequestProperty("Accept", "application/json");
        if (headers != null) {
            for (Map.Entry<String, String> header : headers.entrySet()) {
                if (header.getKey() != null && !header.getKey().isEmpty()
                        && header.getValue() != null && !header.getValue().isEmpty()) {
                    connection.setRequestProperty(header.getKey(), header.getValue());
                }
            }
        }
        connection.setDoOutput(true);
        OutputStream out = connection.getOutputStream();
        try {
            out.write(payload);
        } finally {
            out.close();
        }
        return readResponse(connection);
    }

    private String buildQuery(Map<String, Object> query, Map<String, Object> arguments) {
        if (query == null || query.isEmpty()) {
            return "";
        }
        StringBuilder url = new StringBuilder();
        for (Map.Entry<String, Object> field : query.entrySet()) {
            String value = substituteText(text(field.getValue(), ""), arguments, false);
            if (url.length() > 0) {
                url.append('&');
            }
            url.append(urlEncode(field.getKey()))
                    .append('=')
                    .append(urlEncode(value));
        }
        return url.toString();
    }

    private void applyHeaders(HttpURLConnection connection, Map<String, Object> headers,
                              Map<String, Object> arguments) {
        if (headers == null) {
            return;
        }
        for (Map.Entry<String, Object> field : headers.entrySet()) {
            connection.setRequestProperty(field.getKey(),
                    substituteText(text(field.getValue(), ""), arguments, false));
        }
    }

    private byte[] buildBody(Object body, Map<String, Object> arguments,
                             HttpURLConnection connection) throws IOException {
        if (body == null) {
            return null;
        }
        Object rendered = substituteNode(body, arguments);
        String contentType = connection.getRequestProperty("Content-Type");
        if (contentType == null || contentType.isEmpty()) {
            connection.setRequestProperty("Content-Type", "application/json");
        }
        return Wire.write(rendered).getBytes(StandardCharsets.UTF_8);
    }

    private UpstreamResult readResponse(HttpURLConnection connection) throws IOException {
        int status;
        try {
            status = connection.getResponseCode();
        } catch (IOException e) {
            connection.disconnect();
            throw e;
        }
        InputStream stream = status >= 400 ? connection.getErrorStream() : connection.getInputStream();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        boolean truncated = false;
        if (stream != null) {
            byte[] buffer = new byte[4096];
            int limit = Math.max(1, properties.getUpstreamMaxResponseBytes());
            int read;
            try {
                while ((read = stream.read(buffer)) != -1) {
                    if (bytes.size() + read > limit) {
                        bytes.write(buffer, 0, limit - bytes.size());
                        truncated = true;
                        break;
                    }
                    bytes.write(buffer, 0, read);
                }
            } finally {
                stream.close();
            }
        }
        connection.disconnect();
        return new UpstreamResult(status, new String(bytes.toByteArray(), StandardCharsets.UTF_8),
                truncated);
    }

    /** 文本中的占位替换；pathSegment=true 时仅对替换进来的值做 URL 段编码，模板原文不动。 */
    String substituteText(String template, Map<String, Object> arguments, boolean pathSegment) {
        Matcher matcher = REFERENCE.matcher(template);
        StringBuilder out = new StringBuilder();
        int last = 0;
        while (matcher.find()) {
            Object value = resolve(arguments, matcher.group(1));
            out.append(template, last, matcher.start());
            String rendered = text(value, "");
            out.append(pathSegment ? urlEncode(rendered) : rendered);
            last = matcher.end();
        }
        out.append(template.substring(last));
        return out.toString();
    }

    /**
     * 深度替换：字符串节点整串占位换成原类型值（对象/数组保持结构），
     * 混排占位按文本展开；对象与数组递归。
     */
    Object substituteNode(Object node, Map<String, Object> arguments) {
        if (node instanceof String) {
            String template = (String) node;
            Matcher matcher = REFERENCE.matcher(template);
            if (matcher.find() && matcher.start() == 0 && matcher.end() == template.length()) {
                Object resolved = resolve(arguments, matcher.group(1));
                return resolved == null ? null : deepCopy(resolved);
            }
            Matcher all = REFERENCE.matcher(template);
            StringBuilder out = new StringBuilder();
            int last = 0;
            while (all.find()) {
                out.append(template, last, all.start())
                        .append(text(resolve(arguments, all.group(1)), ""));
                last = all.end();
            }
            out.append(template.substring(last));
            return out.toString();
        }
        if (node instanceof Map) {
            Map<String, Object> copy = new LinkedHashMap<String, Object>();
            for (Map.Entry<?, ?> field : ((Map<?, ?>) node).entrySet()) {
                copy.put(String.valueOf(field.getKey()),
                        substituteNode(field.getValue(), arguments));
            }
            return copy;
        }
        if (node instanceof List) {
            List<Object> copy = new ArrayList<Object>();
            for (Object item : (List<?>) node) {
                copy.add(substituteNode(item, arguments));
            }
            return copy;
        }
        return node;
    }

    /** 结构值浅拷贝（Map/List），防模板替换后甲方入参对象被后续修改串联污染。 */
    private static Object deepCopy(Object node) {
        if (node instanceof Map) {
            Map<String, Object> copy = new LinkedHashMap<String, Object>();
            for (Map.Entry<?, ?> field : ((Map<?, ?>) node).entrySet()) {
                copy.put(String.valueOf(field.getKey()), deepCopy(field.getValue()));
            }
            return copy;
        }
        if (node instanceof List) {
            List<Object> copy = new ArrayList<Object>();
            for (Object item : (List<?>) node) {
                copy.add(deepCopy(item));
            }
            return copy;
        }
        return node;
    }

    /** 按点号路径取参数值；路径不存在抛公开文案异常由上层包装。 */
    Object resolve(Map<String, Object> arguments, String dotPath) {
        Object current = arguments;
        for (String segment : dotPath.split("\\.")) {
            if (!(current instanceof Map) || !((Map<?, ?>) current).containsKey(segment)) {
                throw new IllegalArgumentException("占位参数不存在: " + dotPath);
            }
            current = ((Map<?, ?>) current).get(segment);
        }
        return current;
    }

    /** 结构值序列化为紧凑 JSON 文本；字符串值去引号；null 展开为空串。 */
    private static String text(Object value, String fallback) {
        if (value == null) {
            return fallback;
        }
        if (value instanceof String) {
            return (String) value;
        }
        if (value instanceof Map || value instanceof List) {
            return Wire.write(value);
        }
        return String.valueOf(value);
    }

    private static Map<String, Object> map(Object node) {
        if (!(node instanceof Map)) {
            return null;
        }
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        for (Map.Entry<?, ?> field : ((Map<?, ?>) node).entrySet()) {
            out.put(String.valueOf(field.getKey()), field.getValue());
        }
        return out;
    }

    private static String urlEncode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    /** 供校验器复用：提取工具模板中引用的全部入参占位路径（path/query/headers/body，去重保序）。 */
    public static List<String> placeholders(Map<String, Object> tool) {
        return refs(tool, PLACEHOLDER);
    }

    /** 供校验器复用：提取工具模板中引用的全部出栈身份引用名（去重保序）。 */
    public static List<String> injectRefs(Map<String, Object> tool) {
        return refs(tool, INJECT_REF);
    }

    private static List<String> refs(Map<String, Object> tool, Pattern pattern) {
        List<String> found = new ArrayList<String>();
        collect(text(tool == null ? null : tool.get("path"), ""), pattern, found);
        collectAll(tool == null ? null : tool.get("query"), pattern, found);
        collectAll(tool == null ? null : tool.get("headers"), pattern, found);
        collectAll(tool == null ? null : tool.get("body"), pattern, found);
        return found;
    }

    private static void collectAll(Object node, Pattern pattern, List<String> found) {
        if (node == null) {
            return;
        }
        if (node instanceof String) {
            collect((String) node, pattern, found);
            return;
        }
        if (node instanceof Map) {
            for (Object value : ((Map<?, ?>) node).values()) {
                collectAll(value, pattern, found);
            }
            return;
        }
        if (node instanceof List) {
            for (Object item : (List<?>) node) {
                collectAll(item, pattern, found);
            }
        }
    }

    private static void collect(String text, Pattern pattern, List<String> found) {
        Matcher matcher = pattern.matcher(text == null ? "" : text);
        while (matcher.find()) {
            if (!found.contains(matcher.group(1))) {
                found.add(matcher.group(1));
            }
        }
    }
}
