package com.zifang.z.mcp.core.servicehub.mcp;

import com.zifang.z.mcp.core.json.Wire;
import com.zifang.z.mcp.core.registry.McpRegistry;
import com.zifang.z.mcp.core.servicehub.ServiceHubCallAuditor;
import com.zifang.z.mcp.core.servicehub.ServiceHubProperties;
import com.zifang.z.mcp.core.servicehub.domain.McpServiceDataService;
import com.zifang.z.mcp.core.servicehub.domain.McpServiceEntity;
import com.zifang.z.mcp.core.servicehub.executor.McpUpstreamExecutor;
import com.zifang.z.mcp.core.servicehub.executor.UpstreamResult;
import com.zifang.z.mcp.core.servicehub.security.McpUpstreamAuth;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 服务定义域动态工具源（future-brain McpHubToolSource 的移植）：把已发布服务的
 * published_config 渲染为本机注册表（{@link McpRegistry}）里的动态工具。
 *
 * <p>发布/停用/启用后由服务层在事务提交后调 {@link #refresh()} 全量对账；
 * 应用重启后由 ZMcpServiceHubAutoConfiguration 的 ApplicationRunner 重挂全部
 * PUBLISHED 服务。绑定只存 effectiveName → (tenant, serviceCode)，配置与 Cookie
 * 每次调用直读库，不做长缓存。
 *
 * <p>注册走 {@code registry.tool(name).server("servicehub")...}：McpRegistry 的撞名
 * 规则是"撞了才加 server__ 前缀"（NAMESPACE_SEPARATOR="__"），所以生效名可能与
 * 广报名不同——绑定表按注册返回的生效名登记，注销只动自己登记过的名字，绝不
 * 误删内置/其它上游的工具。
 */
public class ServiceHubToolRegistrar implements DisposableBean {

    /** 注册表里本域工具的 server 归属名。 */
    public static final String SERVER_NAME = "servicehub";

    private static final Logger log = LoggerFactory.getLogger(ServiceHubToolRegistrar.class);

    private final McpRegistry registry;
    private final McpServiceDataService data;
    private final McpUpstreamExecutor executor;
    private final McpUpstreamAuth auth;
    private final ServiceHubProperties properties;
    /** 工具调用审计回调（可空，旁路失败不影响调用结果）。 */
    private final ServiceHubCallAuditor auditor;
    /** 工具名（配置里的 name）→ 已注册的生效名，用于重发布时先注销再注册。 */
    private final Map<String, String> registered = new ConcurrentHashMap<String, String>();
    /** 生效名 → 归属服务，调用时按它取库。 */
    private final Map<String, Binding> bindings = new ConcurrentHashMap<String, Binding>();
    private final Object refreshLock = new Object();

    public ServiceHubToolRegistrar(McpRegistry registry, McpServiceDataService data,
                                   McpUpstreamExecutor executor, McpUpstreamAuth auth,
                                   ServiceHubProperties properties) {
        this(registry, data, executor, auth, properties, null);
    }

    public ServiceHubToolRegistrar(McpRegistry registry, McpServiceDataService data,
                                   McpUpstreamExecutor executor, McpUpstreamAuth auth,
                                   ServiceHubProperties properties, ServiceHubCallAuditor auditor) {
        this.registry = registry;
        this.data = data;
        this.executor = executor;
        this.auth = auth;
        this.properties = properties;
        this.auditor = auditor;
    }

    /** 按配置里的工具名（或注册后的生效名）查归属服务；未受本域绑定返回 null。 */
    public Binding resolve(String toolName) {
        if (toolName == null) {
            return null;
        }
        String effective = registered.get(toolName);
        if (effective == null) {
            effective = toolName;
        }
        return bindings.get(effective);
    }

    /** 全量对账注册表：注销已消失/变更的工具名，先注销再注册当前清单。 */
    public void refresh() {
        synchronized (refreshLock) {
            Map<String, Desired> desired = new LinkedHashMap<String, Desired>();
            for (McpServiceEntity row : data.listPublished()) {
                Map<String, Object> config = parse(row.getPublishedConfig());
                if (config == null) {
                    log.warn("MCP 服务 {} 发布快照不合法，跳过绑定", row.getCode());
                    continue;
                }
                for (Object item : elements(config.get("tools"))) {
                    Map<String, Object> tool = item instanceof Map ? castMap(item) : null;
                    String name = tool == null ? null : text(tool.get("name"));
                    if (!StringUtils.hasText(name)) {
                        continue;
                    }
                    if (desired.containsKey(name)) {
                        log.warn("MCP 工具名 {} 跨服务重复，仅绑定首个服务", name);
                        continue;
                    }
                    desired.put(name, new Desired(tool, new Binding(row.getTenantCode(), row.getCode())));
                }
            }
            // 注销已消失的名字
            for (String gone : new LinkedHashSet<String>(registered.keySet())) {
                if (!desired.containsKey(gone)) {
                    String effective = registered.remove(gone);
                    if (effective != null) {
                        registry.unregister(effective);
                        bindings.remove(effective);
                    }
                }
            }
            // 无论归属是否变化都重注册：发布快照更新后 schema/描述必须跟着换
            for (Map.Entry<String, Desired> entry : desired.entrySet()) {
                String name = entry.getKey();
                Desired want = entry.getValue();
                try {
                    String prior = registered.remove(name);
                    if (prior != null) {
                        registry.unregister(prior);
                        bindings.remove(prior);
                    }
                    String effective = registry.tool(name)
                            .server(SERVER_NAME)
                            .description(text(want.tool.get("description")))
                            .inputSchema(inputSchema(want.tool))
                            .register(new BoundTool(name, want.binding));
                    registered.put(name, effective);
                    bindings.put(effective, want.binding);
                } catch (RuntimeException e) {
                    log.warn("MCP 工具 {} 注册失败：{}", name, e.getMessage());
                }
            }
        }
    }

    /** 启动重建入口：单次失败只记日志，不让数据库抖动挡住应用启动。 */
    public void rebuildSafely() {
        try {
            refresh();
        } catch (RuntimeException e) {
            log.warn("MCP 服务定义域启动重建失败：{}", e.getMessage());
        }
    }

    @Override
    public void destroy() {
        synchronized (refreshLock) {
            for (String effective : new LinkedHashSet<String>(registered.values())) {
                registry.unregister(effective);
            }
            registered.clear();
            bindings.clear();
        }
    }

    /** 已绑定工具的执行适配器：入参校验由注册表完成，这里只做取数、执行与错误文案。 */
    final class BoundTool implements McpRegistry.ToolExecutor {
        private final String name;
        private final Binding binding;

        BoundTool(String name, Binding binding) {
            this.name = name;
            this.binding = binding;
        }

        @Override
        public Object execute(Map<String, Object> arguments) throws Exception {
            long started = System.currentTimeMillis();
            try {
                Object value = executeInternal(arguments);
                audit(true, null, System.currentTimeMillis() - started);
                return value;
            } catch (RuntimeException e) {
                audit(false, e.getMessage(), System.currentTimeMillis() - started);
                throw e;
            }
        }

        private Object executeInternal(Map<String, Object> arguments) throws Exception {
            McpServiceEntity row = data.byCode(binding.tenant, binding.serviceCode, false);
            if (row == null || !McpServiceEntity.STATUS_PUBLISHED.equals(row.getStatus())) {
                throw new IllegalStateException("工具已下线或不存在");
            }
            Map<String, Object> config = parse(row.getPublishedConfig());
            Map<String, Object> tool = config == null ? null : findTool(config, name);
            if (tool == null) {
                throw new IllegalStateException("工具已下线或不存在");
            }
            McpUpstreamAuth.StoredAuth stored;
            try {
                stored = auth.resolve(row);
            } catch (RuntimeException e) {
                throw new IllegalStateException("上游凭据不可用，请联系服务配置方");
            }
            try {
                UpstreamResult result = auth.exchange(executor, config, tool,
                        arguments == null ? new LinkedHashMap<String, Object>() : arguments,
                        binding.getTenant(), binding.getServiceCode(), stored, true);
                if (result.getStatus() == 401 || result.getStatus() == 403) {
                    throw new IllegalStateException("上游凭据可能失效，请联系服务配置方");
                }
                if (result.getStatus() < 200 || result.getStatus() >= 400) {
                    throw new IllegalStateException("上游调用失败（HTTP " + result.getStatus() + "）"
                            + preview(result.getBody()));
                }
                return result.getBody() == null ? "" : result.getBody();
            } catch (java.io.IOException e) {
                throw new IllegalStateException("上游调用失败：网络错误或超时");
            } catch (IllegalArgumentException e) {
                throw new IllegalStateException("工具参数无效：" + e.getMessage());
            }
        }

        /** 审计旁路：失败只记日志，不影响调用结果。 */
        private void audit(boolean success, String error, long durationMs) {
            if (auditor == null) {
                return;
            }
            try {
                String message = error == null ? null
                        : (error.length() > 500 ? error.substring(0, 500) : error);
                auditor.record(binding.getTenant(), binding.getServiceCode(), name,
                        success, message, Math.max(0L, durationMs));
            } catch (RuntimeException e) {
                log.warn("MCP 工具调用审计失败: {}", e.getMessage());
            }
        }
    }

    /** schema 缺席/非法的快照（外部直改库）降级为空 object，不让单个坏工具顶掉整次刷新。 */
    private static String inputSchema(Map<String, Object> tool) {
        Object schema = tool.get("schema");
        return schema instanceof Map ? Wire.write(schema) : "{\"type\":\"object\"}";
    }

    private static Map<String, Object> findTool(Map<String, Object> config, String name) {
        for (Object item : elements(config.get("tools"))) {
            if (item instanceof Map && name.equals(text(castMap(item).get("name")))) {
                return castMap(item);
            }
        }
        return null;
    }

    private Map<String, Object> parse(String config) {
        if (!StringUtils.hasText(config)) {
            return null;
        }
        return Wire.toMap(Wire.read(config));
    }

    private static String preview(String body) {
        if (body == null || body.isEmpty()) {
            return "";
        }
        String flat = body.replaceAll("\\s+", " ").trim();
        return flat.length() > 200 ? "：" + flat.substring(0, 200) + "…" : "：" + flat;
    }

    private static List<Object> elements(Object node) {
        List<Object> out = new ArrayList<Object>();
        if (node instanceof List) {
            out.addAll((List<?>) node);
        }
        return out;
    }

    private static String text(Object value) {
        return value instanceof String ? (String) value : null;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> castMap(Object node) {
        return (Map<String, Object>) node;
    }

    /** 工具名到服务的绑定关系。 */
    public static final class Binding {
        private final String tenant;
        private final String serviceCode;

        public Binding(String tenant, String serviceCode) {
            this.tenant = tenant;
            this.serviceCode = serviceCode;
        }

        public String getTenant() {
            return tenant;
        }

        public String getServiceCode() {
            return serviceCode;
        }
    }

    private static final class Desired {
        final Map<String, Object> tool;
        final Binding binding;

        Desired(Map<String, Object> tool, Binding binding) {
            this.tool = tool;
            this.binding = binding;
        }
    }
}
