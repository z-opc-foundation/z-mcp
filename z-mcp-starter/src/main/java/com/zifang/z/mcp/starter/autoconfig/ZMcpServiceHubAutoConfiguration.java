package com.zifang.z.mcp.starter.autoconfig;

import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import com.zifang.z.mcp.core.registry.McpRegistry;
import com.zifang.z.mcp.core.servicehub.ServiceHubProperties;
import com.zifang.z.mcp.core.servicehub.ak.McpAkDataService;
import com.zifang.z.mcp.core.servicehub.ak.McpAkService;
import com.zifang.z.mcp.core.servicehub.ak.McpAkIdentity;
import com.zifang.z.mcp.core.servicehub.domain.McpServiceDataService;
import com.zifang.z.mcp.core.servicehub.domain.mapper.McpAkMapper;
import com.zifang.z.mcp.core.servicehub.domain.mapper.McpServiceMapper;
import com.zifang.z.mcp.core.servicehub.executor.McpUpstreamExecutor;
import com.zifang.z.mcp.core.servicehub.mcp.ServiceHubToolRegistrar;
import com.zifang.z.mcp.core.servicehub.security.FormUpstreamLoginClient;
import com.zifang.z.mcp.core.servicehub.security.McpUpstreamAuth;
import com.zifang.z.mcp.core.servicehub.security.ServiceHubCredentialCipher;
import com.zifang.z.mcp.core.servicehub.security.UpstreamLoginClient;
import com.zifang.z.mcp.core.servicehub.service.McpServiceHubService;
import com.zifang.z.mcp.core.servicehub.service.McpTryCallService;
import com.zifang.z.mcp.starter.mcp.define.McpAccessPolicy;
import org.mybatis.spring.annotation.MapperScan;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.AutoConfigureAfter;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;

import javax.sql.DataSource;

/**
 * 服务定义域自动装配 — 条件装配，缺省完全不生效：
 * <ol>
 *   <li>类路径有 JDBC DataSource 与 mybatis-plus（宿主自己声明的 jdbc/datasource starter；
 *       z-mcp-core 对 mybatis-plus 是 optional、z-mcp-starter 是 provided，纯进程用法
 *       的 classpath 上根本没有这一族，name 形式的条件守住缺席情形）；</li>
 *   <li>容器里有 DataSource bean（没有 DB 就是纯进程，整个域不存在）；</li>
 *   <li>{@code z.mcp.service-hub.enabled=true}（跟随 {@link ZMcpAutoConfiguration} 的
 *       {@code z.mcp.enabled} 风格，双开关都开才装配）。</li>
 * </ol>
 *
 * <p>Mapper 不加 @Mapper 注解，由这里的 @MapperScan 在条件装配内注册；分页拦截器
 * 仅在宿主没有配 MybatisPlusInterceptor 时补一个（宿主自定义时不覆盖）。
 * 应用重启后的工具重建由 ApplicationRunner 调 {@link ServiceHubToolRegistrar#rebuildSafely()}。
 */
@Configuration
@ConditionalOnClass(name = {"javax.sql.DataSource",
        "com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor"})
@ConditionalOnBean(DataSource.class)
@ConditionalOnProperty(name = "z.mcp.service-hub.enabled", havingValue = "true")
@AutoConfigureAfter({DataSourceAutoConfiguration.class, MybatisPlusAutoConfiguration.class})
@EnableConfigurationProperties(ServiceHubProperties.class)
@MapperScan(basePackages = "com.zifang.z.mcp.core.servicehub.domain.mapper")
@ComponentScan(basePackages = "com.zifang.z.mcp.starter.servicehub")
public class ZMcpServiceHubAutoConfiguration {

    private static final Logger log = LoggerFactory.getLogger(ZMcpServiceHubAutoConfiguration.class);

    /** 分页拦截器：宿主没配 MP 拦截器时补一个，page 查询才有 LIMIT 与 total。 */
    @Bean
    @ConditionalOnMissingBean(MybatisPlusInterceptor.class)
    public MybatisPlusInterceptor mcpServiceHubPaginationInterceptor() {
        MybatisPlusInterceptor interceptor = new MybatisPlusInterceptor();
        interceptor.addInnerInterceptor(new PaginationInnerInterceptor(DbType.MYSQL));
        return interceptor;
    }

    @Bean
    @ConditionalOnMissingBean
    public McpServiceDataService mcpServiceDataService(McpServiceMapper mapper) {
        return new McpServiceDataService(mapper);
    }

    @Bean
    @ConditionalOnMissingBean
    public ServiceHubCredentialCipher serviceHubCredentialCipher(ServiceHubProperties properties) {
        return new ServiceHubCredentialCipher(properties);
    }

    @Bean
    @ConditionalOnMissingBean
    public McpUpstreamExecutor mcpUpstreamExecutor(ServiceHubProperties properties) {
        return new McpUpstreamExecutor(properties);
    }

    @Bean
    @ConditionalOnMissingBean(UpstreamLoginClient.class)
    public UpstreamLoginClient upstreamLoginClient(ServiceHubProperties properties) {
        return new FormUpstreamLoginClient(properties);
    }

    @Bean
    @ConditionalOnMissingBean
    public McpUpstreamAuth mcpUpstreamAuth(ServiceHubCredentialCipher cipher,
                                           UpstreamLoginClient loginClient,
                                           ServiceHubProperties properties) {
        return new McpUpstreamAuth(cipher, loginClient, properties);
    }

    @Bean(destroyMethod = "destroy")
    @ConditionalOnMissingBean
    public ServiceHubToolRegistrar serviceHubToolRegistrar(
            McpRegistry registry, McpServiceDataService data,
            McpUpstreamExecutor executor, McpUpstreamAuth auth,
            ServiceHubProperties properties) {
        return new ServiceHubToolRegistrar(registry, data, executor, auth, properties);
    }

    @Bean
    @ConditionalOnMissingBean
    public McpServiceHubService mcpServiceHubService(
            McpRegistry registry, McpServiceDataService data,
            ServiceHubCredentialCipher cipher, McpUpstreamAuth auth,
            ServiceHubToolRegistrar registrar, McpUpstreamExecutor executor) {
        return new McpServiceHubService(registry, data, cipher, auth, registrar, executor);
    }

    // ------------------------------------------------------ AK 域与客户端门面

    @Bean
    @ConditionalOnMissingBean
    public McpAkDataService mcpAkDataService(McpAkMapper mapper) {
        return new McpAkDataService(mapper);
    }

    @Bean
    @ConditionalOnMissingBean
    public McpAkService mcpAkService(McpAkDataService data) {
        return new McpAkService(data);
    }

    /**
     * 门面访问裁决：默认放行"已通过 AK 校验的请求"对全部注册工具的访问
     * （FB 市场域同语义）。宿主可实现 McpAccessPolicy 注册为 bean 收敛白名单，
     * OR 组合语义下任一策略放行即生效；本 bean 存在时 starter 的默认全拒绝
     * 兜底不再装配（@ConditionalOnMissingBean）。
     */
    @Bean
    @ConditionalOnMissingBean
    public McpAccessPolicy mcpAkAuthenticatedAccessPolicy() {
        return new McpAccessPolicy() {
            @Override public boolean isAuthenticated() {
                McpAkIdentity identity = com.zifang.z.mcp.core.servicehub.ak.McpAkContext.get();
                return identity != null && identity.getOwnerId() != null
                        && identity.getTenantCode() != null && !identity.getTenantCode().isEmpty();
            }

            @Override public boolean isAllowed(String toolName) {
                return true;
            }
        };
    }

    @Bean
    @ConditionalOnMissingBean
    public McpTryCallService mcpTryCallService(McpAkService akService,
                                               ServiceHubProperties properties) {
        return new McpTryCallService(akService, properties);
    }

    /**
     * 应用重启后重建注册：把所有 PUBLISHED 服务的工具重挂进 McpRegistry。
     * 失败只记日志不挡启动（{@code rebuildSafely}），下一轮发布/停用/启用会再对账。
     */
    @Bean
    public ApplicationRunner mcpServiceHubRegistryRebuild(ServiceHubToolRegistrar registrar) {
        return args -> {
            registrar.rebuildSafely();
            log.info("z-mcp service-hub registry rebuild finished");
        };
    }
}
