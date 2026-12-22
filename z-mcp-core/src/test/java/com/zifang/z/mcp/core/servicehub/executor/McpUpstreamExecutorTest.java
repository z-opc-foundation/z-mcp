package com.zifang.z.mcp.core.servicehub.executor;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.zifang.z.mcp.core.json.Wire;
import com.zifang.z.mcp.core.servicehub.ServiceHubProperties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 上游执行器：模板代入（path/query/headers/body 占位替换）与响应回传，
 * 用内嵌 com.sun.net.httpserver 断言真实请求形态；4xx/5xx 保留真实状态码与正文。
 */
class McpUpstreamExecutorTest {

    private ServiceHubProperties properties;
    private McpUpstreamExecutor executor;
    private HttpServer server;
    private int port;
    private final AtomicReference<String> lastPath = new AtomicReference<String>();
    private final AtomicReference<String> lastCookie = new AtomicReference<String>();
    private final AtomicReference<String> lastBody = new AtomicReference<String>();
    private final AtomicReference<String> lastMethod = new AtomicReference<String>();
    private final AtomicReference<String> lastTraceHeader = new AtomicReference<String>();
    private int respondStatus = 200;
    private String respondBody = "{\"ok\":true}";

    @BeforeEach
    void setUp() throws Exception {
        properties = new ServiceHubProperties();
        properties.setEgressAllowedHosts(java.util.Collections.singletonList("127.0.0.1"));
        executor = new McpUpstreamExecutor(properties);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            lastPath.set(exchange.getRequestURI().toString());
            lastCookie.set(exchange.getRequestHeaders().getFirst("Cookie"));
            lastMethod.set(exchange.getRequestMethod());
            lastTraceHeader.set(exchange.getRequestHeaders().getFirst("X-Trace"));
            lastBody.set(readBody(exchange));
            byte[] bytes = respondBody.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(respondStatus, bytes.length);
            OutputStream out = exchange.getResponseBody();
            try {
                out.write(bytes);
            } finally {
                out.close();
            }
        });
        server.start();
        port = server.getAddress().getPort();
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    private static String readBody(HttpExchange exchange) throws IOException {
        InputStream in = exchange.getRequestBody();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[1024];
        int read;
        while ((read = in.read(buffer)) != -1) {
            out.write(buffer, 0, read);
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    /** 扁平配置形态：{baseUrl, tools:[tool]}；toolJson 是单条工具定义的 JSON。 */
    private Map<String, Object> config(String toolJson) {
        return (Map<String, Object>) Wire.toMap(Wire.read("{\"baseUrl\":\"http://127.0.0.1:"
                + port + "\",\"tools\":[" + toolJson + "]}"));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> toolOf(Map<String, Object> config) {
        return (Map<String, Object>) ((List<?>) config.get("tools")).get(0);
    }

    private static Map<String, Object> args(String... kv) {
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            Object value = kv[i + 1].startsWith("{")
                    ? Wire.toMap(Wire.read(kv[i + 1])) : kv[i + 1];
            out.put(kv[i], value);
        }
        return out;
    }

    @Test
    void substitutesPathQueryAndInjectsCookie() throws Exception {
        Map<String, Object> config = config("{\"name\":\"t\",\"method\":\"GET\","
                + "\"path\":\"/api/contract/{contractNo}\","
                + "\"query\":{\"payerName\":\"{payer.name}\"}}");
        UpstreamResult result = executor.exchange(config, toolOf(config),
                args("contractNo", "C/1", "payer", "{\"name\":\"Acme\"}"), "SESSION=abc");
        assertEquals(200, result.getStatus());
        assertEquals("{\"ok\":true}", result.getBody());
        assertEquals("/api/contract/C%2F1?payerName=Acme", lastPath.get());
        assertEquals("SESSION=abc", lastCookie.get());
        assertEquals("GET", lastMethod.get());
    }

    @Test
    void substitutesHeadersWithPlaceholders() throws Exception {
        Map<String, Object> config = config("{\"name\":\"t\",\"method\":\"GET\","
                + "\"path\":\"/x\",\"headers\":{\"X-Trace\":\"{traceId}\"}}");
        executor.exchange(config, toolOf(config), args("traceId", "tr-9"), (String) null);
        assertEquals("tr-9", lastTraceHeader.get());
    }

    @Test
    void substitutesTypedWholeTokensAndMixedTextInBody() throws Exception {
        Map<String, Object> config = config("{\"name\":\"t\",\"method\":\"POST\","
                + "\"path\":\"/api/save\","
                + "\"body\":{\"contractNo\":\"{contractNo}\",\"payer\":\"{payer}\","
                + "\"note\":\"order {contractNo} paid\"}}");
        executor.exchange(config, toolOf(config),
                args("contractNo", "C1", "payer", "{\"name\":\"Acme\",\"tags\":[\"gold\"]}"), (String) null);
        assertEquals("POST", lastMethod.get());
        Map<String, Object> body = Wire.toMap(Wire.read(lastBody.get()));
        assertEquals("C1", body.get("contractNo"));
        Map<String, Object> payer = (Map<String, Object>) body.get("payer");
        assertEquals("Acme", payer.get("name"));
        assertEquals("gold", ((List<?>) payer.get("tags")).get(0));
        assertEquals("order C1 paid", body.get("note"));
    }

    @Test
    void preservesUpstreamErrorStatusAndBody() throws Exception {
        respondStatus = 502;
        respondBody = "<html>bad gateway</html>";
        Map<String, Object> config = config("{\"name\":\"t\",\"method\":\"GET\",\"path\":\"/x\"}");
        UpstreamResult result = executor.exchange(config, toolOf(config),
                new LinkedHashMap<String, Object>(), (String) null);
        assertEquals(502, result.getStatus());
        assertEquals("<html>bad gateway</html>", result.getBody());
        assertFalse(result.isTruncated());
    }

    @Test
    void keepsRealStatusOnClientError() throws Exception {
        respondStatus = 404;
        respondBody = "{\"error\":\"not found\"}";
        Map<String, Object> config = config("{\"name\":\"t\",\"method\":\"GET\",\"path\":\"/x\"}");
        UpstreamResult result = executor.exchange(config, toolOf(config),
                new LinkedHashMap<String, Object>(), (String) null);
        assertEquals(404, result.getStatus());
        assertEquals("{\"error\":\"not found\"}", result.getBody());
    }

    @Test
    void truncatesOversizedBody() throws Exception {
        StringBuilder big = new StringBuilder();
        for (int i = 0; i < 1000; i++) {
            big.append("y");
        }
        respondBody = big.toString();
        properties.setUpstreamMaxResponseBytes(10);
        Map<String, Object> config = config("{\"name\":\"t\",\"method\":\"GET\",\"path\":\"/x\"}");
        UpstreamResult result = executor.exchange(config, toolOf(config),
                new LinkedHashMap<String, Object>(), (String) null);
        assertEquals(10, result.getBody().length());
        assertTrue(result.isTruncated());
    }

    @Test
    void missingPlaceholderFailsFast() {
        Map<String, Object> config = config("{\"name\":\"t\",\"method\":\"GET\","
                + "\"path\":\"/x\",\"query\":{\"q\":\"{missing.path}\"}}");
        IllegalArgumentException failure = assertThrows(IllegalArgumentException.class,
                () -> executor.exchange(config, toolOf(config),
                        new LinkedHashMap<String, Object>(), (String) null));
        assertTrue(failure.getMessage().contains("missing.path"));
    }

    @Test
    void nullArgumentStillResolvesToEmptyString() throws Exception {
        Map<String, Object> config = config("{\"name\":\"t\",\"method\":\"GET\","
                + "\"path\":\"/x\",\"query\":{\"q\":\"{q}\"}}");
        Map<String, Object> arguments = new LinkedHashMap<String, Object>();
        arguments.put("q", null);
        UpstreamResult result = executor.exchange(config, toolOf(config), arguments, (String) null);
        assertEquals("/x?q=", lastPath.get());
        assertEquals(200, result.getStatus());
    }

    @Test
    void placeholdersCollectsAcrossTemplateLayers() {
        Map<String, Object> tool = toolOf(config("{\"name\":\"t\",\"method\":\"POST\","
                + "\"path\":\"/p/{a}\",\"query\":{\"b\":\"{b}\"},"
                + "\"headers\":{\"h\":\"{h}\"},\"body\":{\"c\":\"{c}\"}}"));
        List<String> found = McpUpstreamExecutor.placeholders(tool);
        assertEquals(java.util.Arrays.asList("a", "b", "h", "c"), found);
    }
}
