package com.zifang.z.mcp.core.servicehub.service;

import com.zifang.z.mcp.core.json.Wire;
import com.zifang.z.mcp.core.servicehub.ServiceHubProperties;
import com.zifang.z.mcp.core.servicehub.ak.McpAkConstants;
import com.zifang.z.mcp.core.servicehub.ak.McpAkService;
import com.zifang.z.mcp.core.servicehub.service.info.DebugInfo;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 在线试调（future-brain McpMarketTryCallService 的移植）：以当前用户自己的 AK 身份，
 * 向本进程 MCP 客户端门面真实发起一次 tools/call，验证 AK 是否有效、工具能否调通。
 *
 * <p>走 HTTP 回环而不是进程内直调，是为了让 AK 拦截器、访问裁决与协议层入参校验
 * 全部真实参与——这正是试调要验证的对象。AK 明文只在服务端内存与请求头中出现，
 * 不进返回对象、日志与失败文案。响应原始状态码与截断正文原样返回，
 * 由前端区分 401（AK 无效）与业务错误。
 */
public class McpTryCallService {

    /** 门面按 AK 反查租户，租户头不参与裁决；带上只为日志与中间件口径一致（FB 同款）。 */
    private static final String TENANT_HEADER = "X-Tenant-Code";

    private final McpAkService akService;
    private final ServiceHubProperties properties;

    public McpTryCallService(McpAkService akService, ServiceHubProperties properties) {
        this.akService = akService;
        this.properties = properties;
    }

    /**
     * 用本人 AK 试调一次工具；endpoint 为本进程 MCP 客户端门面的绝对地址。
     * 非本人 AK 与查无统一由 revealAkCode 报 AK_NOT_FOUND，不泄露存在性。
     */
    public DebugInfo tryCall(String tenant, String ownerId, long akId, String toolName,
                             Map<String, Object> arguments, String endpoint) {
        String akCode = akService.revealAkCode(tenant, akId, ownerId);
        Map<String, Object> params = new LinkedHashMap<String, Object>();
        params.put("name", toolName == null ? "" : toolName);
        params.put("arguments", arguments == null ? new LinkedHashMap<String, Object>() : arguments);
        Map<String, Object> request = new LinkedHashMap<String, Object>();
        request.put("jsonrpc", "2.0");
        request.put("id", "try-call");
        request.put("method", "tools/call");
        request.put("params", params);
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(endpoint).openConnection();
            connection.setRequestMethod("POST");
            connection.setConnectTimeout(properties.getUpstreamConnectTimeoutMillis());
            connection.setReadTimeout(properties.getUpstreamReadTimeoutMillis());
            connection.setRequestProperty("Content-Type", "application/json");
            connection.setRequestProperty("Accept", "application/json");
            connection.setRequestProperty(McpAkConstants.HEADER, akCode);
            connection.setRequestProperty(TENANT_HEADER, tenant == null ? "" : tenant);
            connection.setDoOutput(true);
            byte[] payload = Wire.write(request).getBytes(StandardCharsets.UTF_8);
            OutputStream out = connection.getOutputStream();
            try {
                out.write(payload);
            } finally {
                out.close();
            }
            return read(connection);
        } catch (IOException e) {
            return new DebugInfo(0, null, false, "MCP 端点调用失败：网络错误或超时");
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    /** 原始状态码与截断正文原样返回，由页面区分 401（AK 无效）与业务错误。 */
    private DebugInfo read(HttpURLConnection connection) throws IOException {
        int status = connection.getResponseCode();
        InputStream stream = status >= 400 ? connection.getErrorStream() : connection.getInputStream();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        boolean truncated = false;
        if (stream != null) {
            byte[] buffer = new byte[4096];
            int limit = Math.max(1, properties.getUpstreamMaxResponseBytes());
            int total = 0;
            try {
                int read;
                while ((read = stream.read(buffer)) != -1) {
                    if (total + read > limit) {
                        bytes.write(buffer, 0, limit - total);
                        truncated = true;
                        break;
                    }
                    bytes.write(buffer, 0, read);
                    total += read;
                }
            } finally {
                stream.close();
            }
        }
        return new DebugInfo(status, new String(bytes.toByteArray(), StandardCharsets.UTF_8),
                truncated, null);
    }
}
