package com.zifang.z.mcp.core.servicehub.service;

import com.zifang.z.mcp.api.dto.McpToolDto;
import com.zifang.z.mcp.core.json.Wire;
import com.zifang.z.mcp.core.registry.McpRegistry;
import com.zifang.z.mcp.core.servicehub.ServiceHubException;
import com.zifang.z.mcp.core.servicehub.ServiceHubStatusCode;
import com.zifang.z.mcp.core.servicehub.domain.McpServiceDataService;
import com.zifang.z.mcp.core.servicehub.domain.McpServiceEntity;
import com.zifang.z.mcp.core.servicehub.executor.McpUpstreamExecutor;
import com.zifang.z.mcp.core.servicehub.executor.UpstreamResult;
import com.zifang.z.mcp.core.servicehub.mcp.ServiceHubToolRegistrar;
import com.zifang.z.mcp.core.servicehub.security.ServiceHubCredentialCipher;
import com.zifang.z.mcp.core.servicehub.service.info.DebugInfo;
import com.zifang.z.mcp.core.servicehub.service.info.ServiceInfo;
import com.zifang.z.mcp.core.servicehub.service.info.ServicePage;
import com.zifang.z.mcp.core.servicehub.service.param.ServiceSaveParam;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * MCP 服务领域入口（future-brain McpHubService 的移植）：配置校验、工具名查重、
 * 保存/发布/停用/启用/调试状态机在此收敛；租户身份由调用方（starter 控制器从
 * X-Tenant-Code/X-User-Id 头解析）传入，本类不感知传输层。
 */
public class McpServiceHubService {

    private final McpRegistry registry;
    private final McpServiceDataService data;
    private final ServiceHubCredentialCipher cipher;
    private final ServiceHubToolRegistrar toolSource;
    private final McpUpstreamExecutor executor;

    public McpServiceHubService(McpRegistry registry, McpServiceDataService data,
                                ServiceHubCredentialCipher cipher, ServiceHubToolRegistrar toolSource,
                                McpUpstreamExecutor executor) {
        this.registry = registry;
        this.data = data;
        this.cipher = cipher;
        this.toolSource = toolSource;
        this.executor = executor;
    }

    /** 分页清单：卡片字段，不带配置体。 */
    public ServicePage page(long current, long size, String keyword, String status, String tenant) {
        check(current >= 1 && size >= 1 && size <= 100, ServiceHubStatusCode.PARAM_INVALID);
        check(status == null || StringUtils.hasText(status), ServiceHubStatusCode.PARAM_INVALID);
        Page<McpServiceEntity> page = data.page(tenant, keyword, status, current, size);
        List<ServiceInfo> records = new ArrayList<ServiceInfo>();
        for (McpServiceEntity row : page.getRecords()) {
            records.add(summary(row));
        }
        return new ServicePage(records, page.getTotal());
    }

    /** 详情：含草稿与发布快照两份配置；Cookie 只回是否已配置。 */
    public ServiceInfo detail(String code, String tenant) {
        text(code, 64, true);
        McpServiceEntity row = data.byCode(tenant, code, false);
        if (row == null) {
            throw new ServiceHubException(ServiceHubStatusCode.NOT_FOUND);
        }
        return info(row, true);
    }

    /** 保存草稿：create=true 新建（编码不得已存在），false 更新（必须已存在）。 */
    @Transactional
    public ServiceInfo save(ServiceSaveParam param, boolean create, String tenant, String actor) {
        check(param != null && StringUtils.hasText(param.getCode()),
                ServiceHubStatusCode.PARAM_INVALID);
        McpServiceEntity row = data.byCode(tenant, param.getCode().trim(), true);
        if (create) {
            check(row == null, ServiceHubStatusCode.CODE_EXISTS);
            row = new McpServiceEntity();
            row.setTenantCode(tenant);
            row.setCode(param.getCode().trim());
            row.setStatus(McpServiceEntity.STATUS_DRAFT);
            row.setCreateTime(LocalDateTime.now());
            row.setCreateBy(actor);
        } else {
            check(row != null, ServiceHubStatusCode.NOT_FOUND);
        }
        Map<String, Object> config = draftConfig(param);
        List<Map<String, Object>> tools = new ArrayList<Map<String, Object>>();
        for (Object tool : elements(config.get("tools"))) {
            if (tool instanceof Map) {
                tools.add(castMap(tool));
            }
        }
        McpServiceConfigValidator.validateService(row.getCode(), param.getName(),
                param.getDescription(), param.getBaseUrl(), tools);
        checkToolNamesUnique(tenant, row.getCode(), tools,
                new HashSet<String>(toolNames(row.getPublishedConfig())));

        row.setName(param.getName().trim());
        row.setDescription(empty(param.getDescription()));
        row.setDraftConfig(Wire.write(config));
        row.setUpdateTime(LocalDateTime.now());
        row.setUpdateBy(actor);
        if (StringUtils.hasText(param.getCookie())) {
            cipher.encrypt(row, param.getCookie());
        }
        data.save(row);
        return info(row, true);
    }

    /** 发布 = 校验草稿 + 快照拷入 + 状态翻 PUBLISHED；提交后刷新注册表。 */
    @Transactional
    public ServiceInfo publish(String code, String tenant, String actor) {
        text(code, 64, true);
        McpServiceEntity row = data.byCode(tenant, code, true);
        check(row != null, ServiceHubStatusCode.NOT_FOUND);
        Map<String, Object> config = parse(row.getDraftConfig());
        check(config != null, ServiceHubStatusCode.CONFIG_INVALID, "草稿配置不是合法 JSON 对象");
        McpServiceConfigValidator.validateConfig(config);
        LocalDateTime now = LocalDateTime.now();
        data.changeStatus(tenant, code, McpServiceEntity.STATUS_PUBLISHED,
                row.getDraftConfig(), now, actor);
        row.setStatus(McpServiceEntity.STATUS_PUBLISHED);
        row.setPublishedConfig(row.getDraftConfig());
        row.setPublishTime(now);
        refreshAfterCommit();
        return info(row, true);
    }

    /** 停用：工具从 tools/list 消失，配置保留。 */
    @Transactional
    public void disable(String code, String tenant, String actor) {
        text(code, 64, true);
        McpServiceEntity row = data.byCode(tenant, code, true);
        check(row != null, ServiceHubStatusCode.NOT_FOUND);
        check(!McpServiceEntity.STATUS_DISABLED.equals(row.getStatus()),
                ServiceHubStatusCode.PARAM_INVALID);
        data.changeStatus(tenant, code, McpServiceEntity.STATUS_DISABLED, null, null, actor);
        refreshAfterCommit();
    }

    /** 启用：仅停用态可恢复为已发布（回到最近发布快照），快照为空时拒绝。 */
    @Transactional
    public void enable(String code, String tenant, String actor) {
        text(code, 64, true);
        McpServiceEntity row = data.byCode(tenant, code, true);
        check(row != null, ServiceHubStatusCode.NOT_FOUND);
        check(McpServiceEntity.STATUS_DISABLED.equals(row.getStatus()),
                ServiceHubStatusCode.PARAM_INVALID);
        check(StringUtils.hasText(row.getPublishedConfig()), ServiceHubStatusCode.NOT_PUBLISHED);
        data.changeStatus(tenant, code, McpServiceEntity.STATUS_PUBLISHED, null, null, actor);
        refreshAfterCommit();
    }

    /** 在线调试：对草稿配置用真实参数试调一次上游；返回原始状态码与截断正文。 */
    public DebugInfo debug(String code, String toolName, Map<String, Object> arguments,
                           String tenant) {
        text(code, 64, true);
        text(toolName, 64, true);
        McpServiceEntity row = data.byCode(tenant, code, false);
        if (row == null) {
            throw new ServiceHubException(ServiceHubStatusCode.NOT_FOUND);
        }
        Map<String, Object> config = parse(row.getDraftConfig());
        if (config == null) {
            return new DebugInfo(0, null, false, "草稿配置不是合法 JSON 对象");
        }
        Map<String, Object> tool = null;
        for (Object node : elements(config.get("tools"))) {
            if (node instanceof Map
                    && toolName.equals(text(castMap(node).get("name")))) {
                tool = castMap(node);
                break;
            }
        }
        if (tool == null) {
            return new DebugInfo(0, null, false, "工具不存在：" + toolName);
        }
        String cookie = null;
        if (StringUtils.hasText(row.getCookieCipher())) {
            try {
                cookie = cipher.decrypt(row);
            } catch (ServiceHubException e) {
                return new DebugInfo(0, null, false, "Cookie 解密失败，请重新保存上游 Cookie");
            }
        }
        try {
            UpstreamResult result = executor.exchange(config, tool,
                    arguments == null ? new LinkedHashMap<String, Object>() : arguments, cookie);
            return new DebugInfo(result.getStatus(), result.getBody(), result.isTruncated(), null);
        } catch (java.io.IOException e) {
            return new DebugInfo(0, null, false, "上游调用失败：网络错误或超时");
        } catch (IllegalArgumentException e) {
            return new DebugInfo(0, null, false, e.getMessage());
        }
    }

    // -------------------------------------------------------------- 配置构建

    /**
     * 草稿配置：新扁平形态 {baseUrl, tools:[{name,description,schema,method,path,
     * query,headers,body}]}。FB 的 {upstream:{baseUrl}}/{http:{...}} 嵌套不再产出。
     */
    private Map<String, Object> draftConfig(ServiceSaveParam param) {
        Map<String, Object> config = new LinkedHashMap<String, Object>();
        config.put("baseUrl", empty(param.getBaseUrl()).trim());
        List<Object> tools = new ArrayList<Object>();
        if (param.getTools() != null) {
            for (ServiceSaveParam.ToolParam tool : param.getTools()) {
                Map<String, Object> node = new LinkedHashMap<String, Object>();
                node.put("name", empty(tool.getName()).trim());
                node.put("description", empty(tool.getDescription()));
                node.put("schema", tool.getSchema() == null
                        ? new LinkedHashMap<String, Object>() : tool.getSchema());
                node.put("method", empty(tool.getMethod()).trim().toUpperCase());
                node.put("path", empty(tool.getPath()));
                if (tool.getQuery() != null) {
                    node.put("query", tool.getQuery());
                }
                if (tool.getHeaders() != null) {
                    node.put("headers", tool.getHeaders());
                }
                if (tool.getBody() != null) {
                    node.put("body", tool.getBody());
                }
                tools.add(node);
            }
        }
        config.put("tools", tools);
        return config;
    }

    /**
     * 工具名租户内跨服务唯一 + 注册表现有工具（含平台自有）查重。
     * 注册表查重跳过自身发布快照里的工具名：已发布服务在注册表里必然占用自己的工具，
     * 编辑保存不与自身冲突；他人服务与平台工具仍照常拦截。
     */
    private void checkToolNamesUnique(String tenant, String selfCode,
                                      List<Map<String, Object>> tools, Set<String> selfPublishedNames) {
        Set<String> names = new HashSet<String>();
        for (Map<String, Object> tool : tools) {
            names.add(text(tool.get("name")));
        }
        names.remove(null);
        for (McpServiceEntity other : data.listAll(tenant)) {
            if (selfCode.equals(other.getCode())) {
                continue;
            }
            for (String name : toolNames(other.getDraftConfig())) {
                if (names.contains(name)) {
                    throw ServiceHubStatusCode.TOOL_NAME_CONFLICT.fail(name);
                }
            }
            for (String name : toolNames(other.getPublishedConfig())) {
                if (names.contains(name)) {
                    throw ServiceHubStatusCode.TOOL_NAME_CONFLICT.fail(name);
                }
            }
        }
        for (McpToolDto existingTool : registry.listTools()) {
            String existing = existingTool.getName();
            if (existing != null && names.contains(existing)
                    && !selfPublishedNames.contains(existing)) {
                throw ServiceHubStatusCode.TOOL_NAME_CONFLICT.fail(existing);
            }
        }
    }

    private List<String> toolNames(String config) {
        List<String> names = new ArrayList<String>();
        Map<String, Object> node = parse(config);
        if (node == null) {
            return names;
        }
        for (Object tool : elements(node.get("tools"))) {
            String name = tool instanceof Map ? text(castMap(tool).get("name")) : null;
            if (StringUtils.hasText(name)) {
                names.add(name);
            }
        }
        return names;
    }

    // -------------------------------------------------------------- 视图

    private ServiceInfo summary(McpServiceEntity row) {
        return info(row, false);
    }

    private ServiceInfo info(McpServiceEntity row, boolean withConfig) {
        ServiceInfo info = new ServiceInfo();
        info.setCode(row.getCode());
        info.setName(row.getName());
        info.setDescription(row.getDescription());
        info.setStatus(row.getStatus());
        info.setCookieConfigured(StringUtils.hasText(row.getCookieCipher()));
        info.setUpdateTime(row.getUpdateTime());
        info.setPublishTime(row.getPublishTime());
        Map<String, Object> draft = parse(row.getDraftConfig());
        if (draft != null) {
            info.setBaseUrl(text(draft.get("baseUrl")));
            info.setToolCount(elements(draft.get("tools")).size());
            if (withConfig) {
                info.setDraftConfig(draft);
            }
        }
        Map<String, Object> published = parse(row.getPublishedConfig());
        if (published != null && withConfig) {
            info.setPublishedConfig(published);
        }
        info.setHasUnpublishedChanges(McpServiceEntity.STATUS_PUBLISHED.equals(row.getStatus())
                && published != null && !published.equals(draft));
        return info;
    }

    // -------------------------------------------------------------- 小工具

    /** 解析配置 JSON 文本为普通 Map（Wire 读数）；空白/非法/非对象返回 null。 */
    private Map<String, Object> parse(String value) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        return Wire.toMap(Wire.read(value));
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

    /** 发布/停用/启用提交成功后再刷新注册表；无事务上下文时立即执行。 */
    private void refreshAfterCommit() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    toolSource.refresh();
                }
            });
        } else {
            toolSource.refresh();
        }
    }

    private static void text(String value, int maxLen, boolean required) {
        if (value == null || value.isEmpty()) {
            if (required) {
                throw new ServiceHubException(ServiceHubStatusCode.PARAM_INVALID);
            }
            return;
        }
        if (value.length() > maxLen || (required && value.trim().isEmpty())) {
            throw new ServiceHubException(ServiceHubStatusCode.PARAM_INVALID);
        }
    }

    private static String empty(String value) {
        return value == null ? "" : value;
    }

    private static void check(boolean condition, ServiceHubStatusCode status, Object... params) {
        if (!condition) {
            throw params == null || params.length == 0 ? new ServiceHubException(status)
                    : status.fail(params);
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> castMap(Object node) {
        return (Map<String, Object>) node;
    }
}
