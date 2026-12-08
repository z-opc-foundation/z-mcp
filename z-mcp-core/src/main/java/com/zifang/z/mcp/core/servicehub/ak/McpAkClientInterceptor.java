package com.zifang.z.mcp.core.servicehub.ak;

import com.zifang.z.mcp.core.servicehub.ServiceHubException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.util.StringUtils;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * MCP 客户端门面（/api/mcp/v1/client/mcp）的 AK 校验与归属主体还原
 * （future-brain AkMcpClientInterceptor 的移植）。
 *
 * <p>AK 是租户唯一信任源：按 AK 值全局查 mcp_ak 反查绑定租户与归属主体快照，
 * 写入 {@link McpAkContext}；请求体与请求头里的任何租户表达都不参与裁决
 * （门面不读 X-Tenant-Code）。
 *
 * <p>凭据来源优先 {@code Authorization: Bearer}，兼容 {@code X-Z-AK} 请求头。
 * 缺失或无效时按 MCP 规范返回 401 与 {@code WWW-Authenticate: Bearer ...}，
 * 客户端据此识别可授权端点，而不是收到 200 包裹的业务错误码。
 */
public class McpAkClientInterceptor implements HandlerInterceptor {

    /** 本拦截器挂载路径：与门面控制器路径同值。 */
    public static final String PATH_PATTERN = "/api/mcp/v1/client/mcp/**";

    private static final String MDC_AK = "akMasked";

    private static final String AUTHORIZATION = "Authorization";

    private static final String BEARER_PREFIX = "Bearer ";

    private final McpAkService akService;

    public McpAkClientInterceptor(McpAkService akService) {
        this.akService = akService;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response,
                             Object handler) throws Exception {
        String akCode = resolveAkCode(request);
        if (!StringUtils.hasText(akCode)) {
            return unauthorized(response);
        }
        McpAkIdentity identity;
        try {
            identity = akService.verifyIdentity(akCode);
        } catch (ServiceHubException ex) {
            if (ex.getCode() == com.zifang.z.mcp.core.servicehub.ServiceHubStatusCode.AK_NOT_FOUND
                    .getCode()) {
                return unauthorized(response);
            }
            throw ex;
        }
        if (identity.getOwnerId() == null || !StringUtils.hasText(identity.getTenantCode())) {
            return unauthorized(response);
        }
        MDC.put(MDC_AK, identity.getAkMasked());
        McpAkContext.set(identity);
        return true;
    }

    /** Bearer 优先，兼容 X-Z-AK；显式 Bearer 为空或使用了其他 scheme 时不再回退。 */
    private String resolveAkCode(HttpServletRequest request) {
        String authorization = request.getHeader(AUTHORIZATION);
        if (StringUtils.hasText(authorization)) {
            String value = authorization.trim();
            if (value.regionMatches(true, 0, BEARER_PREFIX, 0, BEARER_PREFIX.length())) {
                return trimToNull(value.substring(BEARER_PREFIX.length()));
            }
            return null;
        }
        return trimToNull(request.getHeader(McpAkConstants.HEADER));
    }

    /** 401 让 MCP 客户端识别可授权端点；本波无 OAuth 资源元数据，只给 realm。 */
    private boolean unauthorized(HttpServletResponse response) {
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setHeader("WWW-Authenticate", "Bearer realm=\"z-mcp\"");
        return false;
    }

    private String trimToNull(String value) {
        String trimmed = value == null ? "" : value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    /** 门面路径不经过租户拦截器，写入的上下文必须在这里对称回收，防线程复用串身份。 */
    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response,
                                Object handler, Exception ex) {
        McpAkContext.clear();
        MDC.remove(MDC_AK);
    }
}
