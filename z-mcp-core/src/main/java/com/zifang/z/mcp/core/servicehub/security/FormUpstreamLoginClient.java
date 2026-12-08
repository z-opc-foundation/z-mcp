package com.zifang.z.mcp.core.servicehub.security;

import com.zifang.z.mcp.core.json.Wire;
import com.zifang.z.mcp.core.servicehub.ServiceHubException;
import com.zifang.z.mcp.core.servicehub.ServiceHubStatusCode;
import com.zifang.z.mcp.core.servicehub.ServiceHubProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.util.StringUtils;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 内置通用账密登录实现（future-brain McpApexLoginClient 的去 Apex 化版本）：
 * 对配置的登录地址 {@code z.mcp.service-hub.upstream-login-url} 发一次
 * {@code POST application/json}，体为 {@code {accountNo,password,tenantCode}}，
 * 成功（2xx 且有 Set-Cookie）时把所有 {@code k=v} 对拼成一条 Cookie 头文本。
 *
 * <p>与 FB 的差异：不做 Apex 租户提示（tenant-hint）前置查询——那是 Apex SSO 专属步骤；
 * 通用上游没有该协议，需要更复杂握手（验证码、选组织）的上游应由宿主声明自己的
 * {@link UpstreamLoginClient} 实现。未配置登录地址时显式失败（CREDENTIAL_UNAVAILABLE），
 * 不猜测任何缺省地址。账密只在本次调用内存中出现，正文一律读完即弃、不落日志。
 */
public class FormUpstreamLoginClient implements UpstreamLoginClient {

    private static final Logger log = LoggerFactory.getLogger(FormUpstreamLoginClient.class);

    /** 登录响应正文读取上限：只为了把连接读完释放，不做解析。 */
    private static final int DRAIN_MAX_BYTES = 64 * 1024;

    private final ServiceHubProperties properties;

    public FormUpstreamLoginClient(ServiceHubProperties properties) {
        this.properties = properties;
    }

    @Override
    public String login(String tenantCode, String accountNo, String password) {
        String loginUrl = properties.getUpstreamLoginUrl();
        if (!StringUtils.hasText(loginUrl)) {
            // 缺登录地址属于部署配置缺口，不猜测任何缺省地址
            throw new ServiceHubException(ServiceHubStatusCode.CREDENTIAL_UNAVAILABLE);
        }
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(loginUrl.trim()).openConnection();
            connection.setRequestMethod("POST");
            connection.setConnectTimeout(properties.getUpstreamConnectTimeoutMillis());
            connection.setReadTimeout(properties.getUpstreamReadTimeoutMillis());
            connection.setRequestProperty("Content-Type", "application/json");
            connection.setRequestProperty("Accept", "application/json");
            connection.setDoOutput(true);
            Map<String, Object> body = new LinkedHashMap<String, Object>();
            body.put("accountNo", accountNo);
            body.put("password", password);
            if (StringUtils.hasText(tenantCode)) {
                body.put("tenantCode", tenantCode.trim());
            }
            byte[] payload = Wire.write(body).getBytes(StandardCharsets.UTF_8);
            OutputStream out = connection.getOutputStream();
            try {
                out.write(payload);
            } finally {
                out.close();
            }
            int status = connection.getResponseCode();
            drain(connection, status);
            String cookie = collectCookies(connection.getHeaderFields());
            if (status < 200 || status >= 300 || !StringUtils.hasText(cookie)) {
                log.warn("MCP 上游账密登录失败：HTTP {}", status);
                throw new ServiceHubException(ServiceHubStatusCode.AUTH_LOGIN_FAILED);
            }
            return cookie;
        } catch (IOException e) {
            log.warn("MCP 上游账密登录失败：{}", e.getClass().getSimpleName());
            throw new ServiceHubException(ServiceHubStatusCode.AUTH_LOGIN_FAILED);
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    /** 正文丢弃但必须读完以释放连接；内容可能回显敏感信息，不落日志。 */
    private void drain(HttpURLConnection connection, int status) {
        InputStream in;
        try {
            in = status >= 400 ? connection.getErrorStream() : connection.getInputStream();
        } catch (IOException e) {
            // 拿正文失败不影响已拿到的 Cookie 头
            return;
        }
        if (in == null) {
            return;
        }
        try {
            byte[] buffer = new byte[1024];
            int read;
            int total = 0;
            while ((read = in.read(buffer)) != -1 && total < DRAIN_MAX_BYTES) {
                total += read;
            }
        } catch (IOException ignored) {
            // 读失败不影响已拿到的 Cookie 头
        } finally {
            try {
                in.close();
            } catch (IOException ignored) {
                // 关闭失败不影响调用结果
            }
        }
    }

    private String collectCookies(Map<String, List<String>> headers) {
        if (headers == null) {
            return "";
        }
        StringBuilder cookie = new StringBuilder();
        for (Map.Entry<String, List<String>> entry : headers.entrySet()) {
            if (entry.getKey() == null || !"Set-Cookie".equalsIgnoreCase(entry.getKey())) {
                continue;
            }
            for (String value : entry.getValue()) {
                if (value == null) {
                    continue;
                }
                int semicolon = value.indexOf(';');
                String pair = (semicolon >= 0 ? value.substring(0, semicolon) : value).trim();
                if (pair.isEmpty() || !pair.contains("=")) {
                    continue;
                }
                if (cookie.length() > 0) {
                    cookie.append("; ");
                }
                cookie.append(pair);
            }
        }
        return cookie.toString();
    }
}
