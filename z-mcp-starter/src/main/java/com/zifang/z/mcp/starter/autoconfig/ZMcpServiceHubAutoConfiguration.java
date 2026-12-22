package com.zifang.z.mcp.starter.autoconfig;

import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import com.zifang.z.mcp.core.registry.McpRegistry;
import com.zifang.z.mcp.core.security.TransportSecurityGuard;
import com.zifang.z.mcp.core.servicehub.ServiceHubCallAuditor;
import com.zifang.z.mcp.core.servicehub.ServiceHubPermissionProvider;
import com.zifang.z.mcp.core.servicehub.ServiceHubProperties;
import com.zifang.z.mcp.core.servicehub.ak.McpAkDataService;
import com.zifang.z.mcp.core.servicehub.ak.McpAkService;
import com.zifang.z.mcp.core.servicehub.ak.McpAkIdentity;
import com.zifang.z.mcp.core.servicehub.domain.McpServiceDataService;
import com.zifang.z.mcp.core.servicehub.domain.McpServiceVersionDataService;
import com.zifang.z.mcp.core.servicehub.domain.mapper.McpAkMapper;
import com.zifang.z.mcp.core.servicehub.domain.mapper.McpServiceMapper;
import com.zifang.z.mcp.core.servicehub.domain.mapper.McpServiceVersionMapper;
import com.zifang.z.mcp.core.servicehub.executor.McpUpstreamExecutor;
import com.zifang.z.mcp.core.servicehub.mcp.ServiceHubToolRegistrar;
import com.zifang.z.mcp.core.servicehub.security.FormUpstreamLoginClient;
import com.zifang.z.mcp.core.servicehub.security.McpUpstreamAuth;
import com.zifang.z.mcp.core.servicehub.security.ServiceHubCredentialCipher;
import com.zifang.z.mcp.core.servicehub.security.UpstreamLoginClient;
import com.zifang.z.mcp.core.servicehub.service.McpMarketService;
import com.zifang.z.mcp.core.servicehub.service.McpServiceHubService;
import com.zifang.z.mcp.core.servicehub.service.McpTryCallService;
import com.zifang.z.mcp.starter.mcp.define.McpAccessPolicy;
import com.zifang.z.mcp.starter.servicehub.McpAkController;
import com.zifang.z.mcp.starter.servicehub.McpClientController;
import com.zifang.z.mcp.starter.servicehub.McpClientWebConfig;
import com.zifang.z.mcp.starter.servicehub.McpMarketController;
import com.zifang.z.mcp.starter.servicehub.McpServiceController;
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
 * <p>结构约束：类级 {@code @ConditionalOnBean} 不能与 {@code @ComponentScan} 同类——
 * 配置类解析校验会直接抛 "Component scan ... could not be used with conditions in
 * REGISTER_BEAN phase"（2026-12-09 本地拉起实测，带 DB 的宿主一开 service-hub 即崩）。
 * 因此外层只挂类路径/开关这类便宜条件，DataSource 相关条件与全部 Bean 下移到
 * {@link ServiceHubDomain}；控制器不再靠包扫描，显式 {@code @Bean} 注册
 * （WebMvc 的 handler 探测看的是 bean 类型上的注解，@Bean 注册一样生效）。
 *
 * <p>Mapper 不加 @Mapper 注解，由 {@link ServiceHubDomain} 的 @MapperScan 注册；
 * 分页拦截器仅在宿主没有配 MybatisPlusInterceptor 时补一个（宿主自定义时不覆盖）。
 * 应用重启后的工具重建由 ApplicationRunner 调 {@link ServiceHubToolRegistrar#rebuildSafely()}。
 */
@Configuration
@ConditionalOnClass(name = {"javax.sql.DataSource",
        "com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor"})
@ConditionalOnProperty(name = "z.mcp.service-hub.enabled", havingValue = "true")
@AutoConfigureAfter({DataSourceAutoConfiguration.class, MybatisPlusAutoConfiguration.class})
@EnableConfigurationProperties(ServiceHubProperties.class)
public class ZMcpServiceHubAutoConfiguration {

    /**
     * 服务定义域本体：依赖容器里真有 DataSource 才装配。
     * 内嵌配置类不再带 @ComponentScan，控制器走下面的显式 @Bean。
     */
    @Configuration
    @ConditionalOnBean(DataSource.class)
    // 按名字绑定宿主主 factory：多模块宿主（如 z-opc all-in-one）同时存在十几个
    // SqlSessionFactory bean，不指定 ref 时 MapperFactoryBean 按类型注入会因候选不唯一启动失败。
    // 独立进程 / MyBatis-Plus 自动装配的宿主里主 factory 的 bean 名同样是 sqlSessionFactory。
    @MapperScan(basePackages = "com.zifang.z.mcp.core.servicehub.domain.mapper",
            sqlSessionFactoryRef = "sqlSessionFactory")
    static class ServiceHubDomain {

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
        public McpServiceVersionDataService mcpServiceVersionDataService(
                McpServiceVersionMapper mapper, ServiceHubProperties properties) {
            return new McpServiceVersionDataService(mapper, properties);
        }

        /** 连接管理权限提供方缺省按租户全量；宿主可声明自己的实现覆盖。 */
        @Bean
        @ConditionalOnMissingBean
        public ServiceHubPermissionProvider serviceHubPermissionProvider() {
            return new ServiceHubPermissionProvider() {
                @Override
                public boolean tenantWide(String tenantCode, String actorId) {
                    return true;
                }
            };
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
                ServiceHubProperties properties,
                org.springframework.beans.factory.ObjectProvider<ServiceHubCallAuditor> auditor) {
            return new ServiceHubToolRegistrar(registry, data, executor, auth, properties,
                    auditor.getIfAvailable());
        }

        @Bean
        @ConditionalOnMissingBean
        public McpServiceHubService mcpServiceHubService(
                McpRegistry registry, McpServiceDataService data,
                McpServiceVersionDataService versionData,
                ServiceHubCredentialCipher cipher, McpUpstreamAuth auth,
                ServiceHubToolRegistrar registrar, McpUpstreamExecutor executor) {
            return new McpServiceHubService(registry, data, versionData, cipher, auth,
                    registrar, executor);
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
         * OR 组合语义下任一策略放行即生效。无条件注册（不写 @ConditionalOnMissingBean）：
         * 宿主常已有 kb/ontology/memory 等白名单策略 bean，按类型的 missing-bean 判定
         * 会被它们挤掉 ⇒ AK 链路下动态服务工具全部从 tools/list 消失（本地拉起实测）。
         */
        @Bean
        public McpAccessPolicy mcpAkAuthenticatedAccessPolicy(
                ServiceHubToolRegistrar toolRegistrar) {
            return new McpAccessPolicy() {
                @Override public boolean isAuthenticated() {
                    McpAkIdentity identity = com.zifang.z.mcp.core.servicehub.ak.McpAkContext.get();
                    return identity != null && identity.getOwnerId() != null
                            && identity.getTenantCode() != null && !identity.getTenantCode().isEmpty();
                }

                @Override public boolean isAllowed(String toolName) {
                    ServiceHubToolRegistrar.Binding binding = toolRegistrar.resolve(toolName);
                    if (binding == null) {
                        // 非 service-hub 动态工具由其它策略/原有口径裁决
                        return true;
                    }
                    McpAkIdentity identity = com.zifang.z.mcp.core.servicehub.ak.McpAkContext.get();
                    return identity != null && binding.getTenant() != null
                            && binding.getTenant().equals(identity.getTenantCode());
                }
            };
        }

        @Bean
        @ConditionalOnMissingBean
        public McpTryCallService mcpTryCallService(McpAkService akService,
                                                   ServiceHubProperties properties) {
            return new McpTryCallService(akService, properties);
        }

        // ------------------------------------------------------ web 层（原包扫描，显式注册）

        @Bean
        @ConditionalOnMissingBean
        public McpClientWebConfig mcpClientWebConfig(
                McpAkService akService, ServiceHubPermissionProvider permissions) {
            return new McpClientWebConfig(akService, permissions);
        }

        @Bean
        @ConditionalOnMissingBean
        public McpAkController mcpAkController(McpAkService akService) {
            return new McpAkController(akService);
        }

        @Bean
        @ConditionalOnMissingBean
        public McpServiceController mcpServiceController(McpServiceHubService service,
                                                         ServiceHubPermissionProvider permissions) {
            return new McpServiceController(service, permissions);
        }

        @Bean
        @ConditionalOnMissingBean
        public McpMarketService mcpMarketService(McpServiceDataService data,
                                                 McpRegistry registry) {
            return new McpMarketService(data, registry);
        }

        @Bean
        @ConditionalOnMissingBean
        public McpMarketController mcpMarketController(McpMarketService service,
                                                       McpTryCallService tryCallService) {
            return new McpMarketController(service, tryCallService);
        }

        @Bean
        @ConditionalOnMissingBean
        public McpClientController mcpClientController(McpRegistry registry,
                                                       com.zifang.z.mcp.core.properties.McpProperties properties,
                                                       TransportSecurityGuard guard,
                                                       org.springframework.beans.factory.ObjectProvider<McpAccessPolicy> policies) {
            return new McpClientController(registry, properties, guard, policies);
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
}
