package com.zifang.z.mcp.starter.servicehub;

import com.zifang.z.mcp.core.servicehub.ServiceHubCaller;
import com.zifang.z.mcp.core.servicehub.ServiceHubPermissionProvider;
import com.zifang.z.mcp.core.servicehub.ak.McpAkClientInterceptor;
import com.zifang.z.mcp.core.servicehub.ak.McpAkService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.MethodParameter;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.util.List;

/**
 * MCP 客户端门面的拦截器挂载与调用人参数解析：
 * AK 校验与归属主体还原只作用于 {@code /api/mcp/v1/client/mcp/**}；
 * {@link ServiceHubCaller} 从 {@code X-Tenant-Code}/{@code X-User-Id}/{@code X-User-Name}
 * 头解析，全量权限由 {@link ServiceHubPermissionProvider} 裁决。
 */
@Configuration
public class McpClientWebConfig implements WebMvcConfigurer {

    private final McpAkClientInterceptor akInterceptor;
    private final ServiceHubPermissionProvider permissions;

    public McpClientWebConfig(McpAkService akService, ServiceHubPermissionProvider permissions) {
        this.akInterceptor = new McpAkClientInterceptor(akService);
        this.permissions = permissions;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(akInterceptor)
                .addPathPatterns(McpAkClientInterceptor.PATH_PATTERN);
    }

    @Override
    public void addArgumentResolvers(List<HandlerMethodArgumentResolver> resolvers) {
        resolvers.add(new ServiceHubCallerResolver(permissions));
    }

    /** 服务定义域调用人解析：租户/操作人/展示名/全量权限。 */
    static final class ServiceHubCallerResolver implements HandlerMethodArgumentResolver {

        private static final String DEFAULT_TENANT = "default";
        private static final String DEFAULT_ACTOR = "system";

        private final ServiceHubPermissionProvider permissions;

        ServiceHubCallerResolver(ServiceHubPermissionProvider permissions) {
            this.permissions = permissions;
        }

        @Override
        public boolean supportsParameter(MethodParameter parameter) {
            return ServiceHubCaller.class.equals(parameter.getParameterType());
        }

        @Override
        public Object resolveArgument(MethodParameter parameter, ModelAndViewContainer mavContainer,
                                      NativeWebRequest webRequest, WebDataBinderFactory binderFactory) {
            HttpServletRequest request = webRequest.getNativeRequest(HttpServletRequest.class);
            String tenant = header(request, "X-Tenant-Code");
            if (tenant == null) {
                tenant = DEFAULT_TENANT;
            }
            String actor = header(request, "X-User-Id");
            if (actor == null) {
                actor = DEFAULT_ACTOR;
            }
            String name = header(request, "X-User-Name");
            String actorName = name == null ? actor : name;
            boolean tenantWide = permissions == null || permissions.tenantWide(tenant, actor);
            return new ServiceHubCaller(tenant, actor, actorName, tenantWide);
        }

        private static String header(HttpServletRequest request, String name) {
            if (request == null) {
                return null;
            }
            String value = request.getHeader(name);
            return value == null || value.trim().isEmpty() ? null : value.trim();
        }
    }
}
