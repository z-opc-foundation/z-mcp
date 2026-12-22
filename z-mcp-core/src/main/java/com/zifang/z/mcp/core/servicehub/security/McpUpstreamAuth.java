package com.zifang.z.mcp.core.servicehub.security;

import com.zifang.z.mcp.core.servicehub.ServiceHubException;
import com.zifang.z.mcp.core.servicehub.ServiceHubProperties;
import com.zifang.z.mcp.core.servicehub.ServiceHubStatusCode;
import com.zifang.z.mcp.core.servicehub.domain.McpServiceEntity;
import com.zifang.z.mcp.core.servicehub.executor.McpUpstreamExecutor;
import com.zifang.z.mcp.core.servicehub.executor.UpstreamResult;
import com.zifang.z.mcp.core.servicehub.service.param.ServiceSaveParam;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import com.zifang.util.core.lang.StringUtil;

/**
 * 上游鉴权装配：Cookie / AK 直接成请求头；账密走 {@link UpstreamLoginClient} 换会话 Cookie，
 * 会话按租户+服务缓存在本实例内存，TTL 到期或上游 401/403 时重登重试一次。
 * AK 模式的注入头名与值模板来自服务配置（authHeader/authValueTemplate），模板 &lt;...&gt;
 * 槽位替换为凭据；同一份身份值并入报文参数供 ${名字} 引用。明文凭据只在本类内存流转，
 * 异常文案不携带凭据值。
 */
public class McpUpstreamAuth {

    public static final String HEADER_COOKIE = "Cookie";
    public static final String DEFAULT_AK_HEADER = "X-Z-AK";
    /** 值模板里的凭据槽位，如 Bearer &lt;X-Z-AK&gt; 中的 &lt;X-Z-AK&gt;。 */
    private static final Pattern TEMPLATE_SLOT = Pattern.compile("<[^<>]{1,64}>");

    private final ServiceHubCredentialCipher cipher;
    private final UpstreamLoginClient loginClient;
    private final ServiceHubProperties properties;
    private final Map<String, Session> sessions = new ConcurrentHashMap<String, Session>();

    public McpUpstreamAuth(ServiceHubCredentialCipher cipher, UpstreamLoginClient loginClient,
                           ServiceHubProperties properties) {
        this.cipher = cipher;
        this.loginClient = loginClient;
        this.properties = properties;
    }

    /** NONE 形态的鉴权快照（无鉴权调用与测试共用）。 */
    public static StoredAuth noneAuth() {
        return new StoredAuth(McpAuthType.NONE, null);
    }

    /** 已存服务的鉴权快照；凭据缺失、解密失败或与鉴权方式不匹配时抛 54_006。 */
    public StoredAuth resolve(McpServiceEntity row) {
        String type = McpAuthType.of(row);
        if (McpAuthType.NONE.equals(type)) {
            return new StoredAuth(McpAuthType.NONE, null);
        }
        if (!StringUtils.hasText(row.getCookieCipher())) {
            throw unavailable();
        }
        McpCredential credential;
        try {
            credential = McpCredential.parse(cipher.decrypt(row));
        } catch (ServiceHubException e) {
            throw unavailable();
        }
        if (credential == null || !credential.isComplete() || !type.equals(credential.getType())) {
            throw unavailable();
        }
        return new StoredAuth(type, credential);
    }

    /** 草稿鉴权：表单明文直接组装，未保存也能调试；未给 authType 时按历史 cookie 语义兼容。 */
    public StoredAuth resolveDraft(ServiceSaveParam param) {
        String type = StringUtils.hasText(param.getAuthType()) ? param.getAuthType().trim()
                : (StringUtils.hasText(param.getCookie()) ? McpAuthType.COOKIE : McpAuthType.NONE);
        if (!McpAuthType.valid(type)) {
            throw new ServiceHubException(ServiceHubStatusCode.PARAM_INVALID);
        }
        if (McpAuthType.NONE.equals(type)) {
            return new StoredAuth(McpAuthType.NONE, null);
        }
        McpCredential credential;
        if (McpAuthType.COOKIE.equals(type)) {
            credential = McpCredential.cookie(trim(param.getCookie()));
        } else if (McpAuthType.PASSWORD.equals(type)) {
            credential = McpCredential.password(trim(param.getAccountNo()), param.getPassword());
        } else {
            credential = McpCredential.ak(trim(param.getAk()));
        }
        if (!credential.isComplete()) {
            throw new ServiceHubException(ServiceHubStatusCode.AUTH_CREDENTIAL_REQUIRED);
        }
        return new StoredAuth(type, credential);
    }

    /**
     * 带鉴权执行一次上游调用；账号密码模式遇 401/403 视为会话过期，重登后重试一次。
     */
    public UpstreamResult exchange(McpUpstreamExecutor executor, Map<String, Object> config,
                                   Map<String, Object> tool, Map<String, Object> arguments,
                                   String tenantCode, String serviceCode, StoredAuth auth,
                                   boolean useCache) throws IOException {
        Egress egress = egress(tenantCode, serviceCode, config, auth, useCache);
        UpstreamResult result = executor.exchange(config, tool,
                merge(arguments, egress.getInjected()), egress.getHeaders());
        if ((result.getStatus() == 401 || result.getStatus() == 403)
                && McpAuthType.PASSWORD.equals(auth.getAuthType())) {
            invalidate(tenantCode, serviceCode);
            egress = egress(tenantCode, serviceCode, config, auth, useCache);
            result = executor.exchange(config, tool, merge(arguments, egress.getInjected()),
                    egress.getHeaders());
        }
        return result;
    }

    /** 踢掉某服务缓存的登录会话（密码被改、上游踢人后可显式调用）。 */
    public void invalidate(String tenantCode, String serviceCode) {
        sessions.remove(cacheKey(tenantCode, serviceCode));
    }

    /** 出栈身份装配：鉴权头与报文 ${引用} 取值同源生成，账号密码模式一次调用只登录一次。 */
    private Egress egress(String tenantCode, String serviceCode, Map<String, Object> config,
                          StoredAuth auth, boolean useCache) {
        Map<String, String> headers = new HashMap<String, String>();
        Map<String, String> injected = new LinkedHashMap<String, String>();
        if (auth == null || McpAuthType.NONE.equals(auth.getAuthType())) {
            return new Egress(headers, injected);
        }
        McpCredential credential = auth.getCredential();
        if (McpAuthType.COOKIE.equals(auth.getAuthType())) {
            headers.put(HEADER_COOKIE, credential.getCookie());
            injected.put("cookie", credential.getCookie());
        } else if (McpAuthType.AK.equals(auth.getAuthType())) {
            String name = akHeaderName(config);
            String template = config == null ? "" : text(config.get("authValueTemplate"));
            String value = renderAkValue(template, credential.getAk());
            headers.put(name, value);
            injected.put(name, value);
        } else if (McpAuthType.PASSWORD.equals(auth.getAuthType())) {
            String cookie = passwordCookie(tenantCode, serviceCode, credential, useCache);
            headers.put(HEADER_COOKIE, cookie);
            injected.put("session", cookie);
        } else {
            throw unavailable();
        }
        return new Egress(headers, injected);
    }

    /** AK 注入头名：配置了 authHeader 用配置值，否则默认 X-Z-AK。 */
    public static String akHeaderName(Map<String, Object> config) {
        String name = config == null ? "" : trim(text(config.get("authHeader")));
        return StringUtils.hasText(name) ? name : DEFAULT_AK_HEADER;
    }

    /** 值模板渲染：&lt;...&gt; 为凭据槽位（如 Bearer &lt;X-Z-AK&gt;），空模板直接用凭据值。 */
    static String renderAkValue(String template, String ak) {
        if (!StringUtils.hasText(template)) {
            return ak;
        }
        return TEMPLATE_SLOT.matcher(template).replaceAll(Matcher.quoteReplacement(ak));
    }

    /** 报文参数副本：注入的身份值按保留名覆盖同名入参，其余入参照常。 */
    private static Map<String, Object> merge(Map<String, Object> arguments, Map<String, String> injected) {
        Map<String, Object> merged = new LinkedHashMap<String, Object>();
        if (arguments != null) {
            merged.putAll(arguments);
        }
        for (Map.Entry<String, String> item : injected.entrySet()) {
            merged.put(item.getKey(), item.getValue());
        }
        return merged;
    }

    /** 登录换会话：按租户+服务缓存；useCache=false 强制重登（重试路径）。 */
    private String passwordCookie(String tenantCode, String serviceCode, McpCredential credential,
                                  boolean useCache) {
        String key = cacheKey(tenantCode, serviceCode);
        long now = System.currentTimeMillis();
        Session session = sessions.get(key);
        if (useCache && session != null && session.expiresAt > now
                && session.accountNo.equals(credential.getAccountNo())) {
            return session.cookie;
        }
        String cookie = loginClient.login(tenantCode, credential.getAccountNo(),
                credential.getPassword());
        if (useCache) {
            sessions.put(key, new Session(credential.getAccountNo(), cookie,
                    now + Math.max(1, properties.getPasswordSessionTtlSeconds()) * 1000L));
        }
        return cookie;
    }

    private static String cacheKey(String tenantCode, String serviceCode) {
        return (tenantCode == null ? "" : tenantCode) + "\n" + (serviceCode == null ? "" : serviceCode);
    }

    private static String trim(String value) {
        return StringUtil.trimToEmpty(value);
    }

    private static String text(Object value) {
        return value instanceof String ? (String) value : "";
    }

    private static ServiceHubException unavailable() {
        return new ServiceHubException(ServiceHubStatusCode.CREDENTIAL_UNAVAILABLE);
    }

    /** 一次调用使用的鉴权方式与明文凭据；只在本进程内存流转。 */
    public static final class StoredAuth {
        private final String authType;
        private final McpCredential credential;

        StoredAuth(String authType, McpCredential credential) {
            this.authType = authType;
            this.credential = credential;
        }

        public String getAuthType() {
            return authType;
        }

        public McpCredential getCredential() {
            return credential;
        }
    }

    private static final class Session {
        private final String accountNo;
        private final String cookie;
        private final long expiresAt;

        Session(String accountNo, String cookie, long expiresAt) {
            this.accountNo = accountNo;
            this.cookie = cookie;
            this.expiresAt = expiresAt;
        }
    }

    /** 出栈身份产物：请求头 + 报文 ${名字} 的取值（同源一份值）。 */
    private static final class Egress {
        private final Map<String, String> headers;
        private final Map<String, String> injected;

        Egress(Map<String, String> headers, Map<String, String> injected) {
            this.headers = headers;
            this.injected = injected;
        }

        Map<String, String> getHeaders() {
            return headers;
        }

        Map<String, String> getInjected() {
            return injected;
        }
    }
}
