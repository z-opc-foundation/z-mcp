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
import com.zifang.z.mcp.core.servicehub.security.McpAuthType;
import com.zifang.z.mcp.core.servicehub.security.McpCredential;
import com.zifang.z.mcp.core.servicehub.security.McpUpstreamAuth;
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
    private final McpUpstreamAuth auth;
    private final ServiceHubToolRegistrar toolSource;
    private final McpUpstreamExecutor executor;

    public McpServiceHubService(McpRegistry registry, McpServiceDataService data,
                                ServiceHubCredentialCipher cipher, McpUpstreamAuth auth,
                                ServiceHubToolRegistrar toolSource, McpUpstreamExecutor executor) {
        this.registry = registry;
        this.data = data;
        this.cipher = cipher;
        this.auth = auth;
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
        applyCredential(row, param);
        data.save(row);
        return info(row, true);
    }

    /**
     * 凭据落库：给了与鉴权方式匹配的完整凭据就整体加密成 JSON 信封；
     * clearCredential=true 时三密文列写 NULL（updateStrategy=IGNORED 保证真正清空，
     * 否则残留密文会被历史回退语义重新解读成 cookie 凭据）；两者都缺省时保持原值。
     * authType 缺省时按历史语义兼容：给了 Cookie 即 cookie，显式清空即 none，
     * 其余不动行上的既有鉴权方式（存量 Cookie 行照常继续生效）。
     */
    private void applyCredential(McpServiceEntity row, ServiceSaveParam param) {
        boolean explicitType = StringUtils.hasText(param.getAuthType());
        String type = explicitType ? param.getAuthType().trim()
                : (StringUtils.hasText(param.getCookie()) ? McpAuthType.COOKIE
                : (param.isClearCredential() ? McpAuthType.NONE : null));
        if (type != null && !McpAuthType.valid(type)) {
            throw new ServiceHubException(ServiceHubStatusCode.PARAM_INVALID);
        }
        if (type != null) {
            row.setAuthType(type);
        }
        if (param.isClearCredential()) {
            row.setCookieCipher(null);
            row.setCookieIv(null);
            row.setCookieKeyVersion(null);
            return;
        }
        McpCredential credential;
        if (McpAuthType.COOKIE.equals(type)) {
            credential = param.getCookie() == null
                    ? null : McpCredential.cookie(param.getCookie().trim());
        } else if (McpAuthType.PASSWORD.equals(type)) {
            credential = param.getPassword() == null ? null
                    : McpCredential.password(empty(param.getAccountNo()).trim(), param.getPassword());
        } else if (McpAuthType.AK.equals(type)) {
            credential = param.getAk() == null ? null : McpCredential.ak(param.getAk().trim());
        } else {
            credential = null;
        }
        if (credential != null) {
            if (!credential.isComplete()) {
                throw new ServiceHubException(ServiceHubStatusCode.AUTH_CREDENTIAL_REQUIRED);
            }
            cipher.encrypt(row, credential.toJson());
        }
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
        Map<String, Object> tool = findTool(config, toolName);
        if (tool == null) {
            return new DebugInfo(0, null, false, "工具不存在：" + toolName);
        }
        McpUpstreamAuth.StoredAuth stored;
        try {
            stored = auth.resolve(row);
        } catch (ServiceHubException e) {
            return new DebugInfo(0, null, false, "上游凭据不可用，请重新保存与鉴权方式匹配的凭据");
        }
        return exchangeForDebug(config, tool, arguments, tenant, code, stored, true);
    }

    /**
     * 草稿调试（future-brain debug-draft 的移植）：新建服务尚未保存时，
     * 用表单当前配置（含表单明文凭据）真实试调一次上游。
     */
    public DebugInfo debugDraft(ServiceSaveParam param, String toolName,
                                Map<String, Object> arguments) {
        if (param == null) {
            throw new ServiceHubException(ServiceHubStatusCode.PARAM_INVALID);
        }
        text(toolName, 64, true);
        Map<String, Object> config = draftConfig(param);
        List<Map<String, Object>> tools = new ArrayList<Map<String, Object>>();
        for (Object tool : elements(config.get("tools"))) {
            if (tool instanceof Map) {
                tools.add(castMap(tool));
            }
        }
        McpServiceConfigValidator.validateService(empty(param.getCode()).trim(),
                param.getName(), param.getDescription(), param.getBaseUrl(), tools);
        Map<String, Object> tool = findTool(config, toolName);
        if (tool == null) {
            return new DebugInfo(0, null, false, "工具不存在：" + toolName);
        }
        McpUpstreamAuth.StoredAuth stored;
        try {
            stored = auth.resolveDraft(param);
        } catch (ServiceHubException e) {
            return new DebugInfo(0, null, false,
                    e.getCode() == ServiceHubStatusCode.AUTH_CREDENTIAL_REQUIRED.getCode()
                            ? "凭据不完整：请补全与鉴权方式匹配的凭据字段"
                            : "鉴权方式不合法");
        }
        return exchangeForDebug(config, tool, arguments, null, null, stored, false);
    }

    /** 统一的调试执行：401/403 会话重试只对 password 生效（auth.exchange 内置）。 */
    private DebugInfo exchangeForDebug(Map<String, Object> config, Map<String, Object> tool,
                                       Map<String, Object> arguments, String tenant,
                                       String serviceCode, McpUpstreamAuth.StoredAuth stored,
                                       boolean useCache) {
        try {
            UpstreamResult result = auth.exchange(executor, config, tool,
                    arguments == null ? new LinkedHashMap<String, Object>() : arguments,
                    tenant, serviceCode, stored, useCache);
            if (result == null) {
                return new DebugInfo(0, null, false, "上游调用失败：网络错误或超时");
            }
            return new DebugInfo(result.getStatus(), result.getBody(), result.isTruncated(), null);
        } catch (java.io.IOException e) {
            return new DebugInfo(0, null, false, "上游调用失败：网络错误或超时");
        } catch (IllegalArgumentException e) {
            return new DebugInfo(0, null, false, e.getMessage());
        }
    }

    private static Map<String, Object> findTool(Map<String, Object> config, String toolName) {
        for (Object node : elements(config.get("tools"))) {
            if (node instanceof Map && toolName.equals(text(castMap(node).get("name")))) {
                return castMap(node);
            }
        }
        return null;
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
        info.setAuthType(McpAuthType.of(row));
        info.setCredentialConfigured(StringUtils.hasText(row.getCookieCipher()));
        info.setCookieConfigured(info.isCredentialConfigured());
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
