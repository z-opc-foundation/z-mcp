package com.zifang.z.mcp.core.servicehub.service;

import com.zifang.z.mcp.api.dto.McpToolDto;
import com.zifang.z.mcp.core.json.Wire;
import com.zifang.z.mcp.core.registry.McpRegistry;
import com.zifang.z.mcp.core.servicehub.ServiceHubCaller;
import com.zifang.z.mcp.core.servicehub.ServiceHubException;
import com.zifang.z.mcp.core.servicehub.ServiceHubStatusCode;
import com.zifang.z.mcp.core.servicehub.domain.McpServiceDataService;
import com.zifang.z.mcp.core.servicehub.domain.McpServiceEntity;
import com.zifang.z.mcp.core.servicehub.domain.McpServiceVersionDataService;
import com.zifang.z.mcp.core.servicehub.domain.McpServiceVersionEntity;
import com.zifang.z.mcp.core.servicehub.executor.McpUpstreamExecutor;
import com.zifang.z.mcp.core.servicehub.executor.UpstreamResult;
import com.zifang.z.mcp.core.servicehub.mcp.ServiceHubToolRegistrar;
import com.zifang.z.mcp.core.servicehub.security.McpAuthType;
import com.zifang.z.mcp.core.servicehub.security.McpCredential;
import com.zifang.z.mcp.core.servicehub.security.McpUpstreamAuth;
import com.zifang.z.mcp.core.servicehub.security.ServiceHubCredentialCipher;
import com.zifang.z.mcp.core.servicehub.service.info.ConnectInfo;
import com.zifang.z.mcp.core.servicehub.service.info.DebugInfo;
import com.zifang.z.mcp.core.servicehub.service.info.ServiceInfo;
import com.zifang.z.mcp.core.servicehub.service.info.ServicePage;
import com.zifang.z.mcp.core.servicehub.service.info.ServiceVersionExport;
import com.zifang.z.mcp.core.servicehub.service.info.ServiceVersionInfo;
import com.zifang.z.mcp.core.servicehub.service.info.VersionDiffInfo;
import com.zifang.z.mcp.core.servicehub.service.param.ServiceSaveParam;
import com.zifang.z.mcp.core.validation.JsonSchemaValidator;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * MCP 服务领域入口：登录主体、租户、配置校验、工具名查重、发布语义在此收敛；
 * 消费侧裁决在门面访问策略。
 *
 * <p>持有连接管理权限者（caller.tenantWide）按租户全量操作；仅持「我的连接」者收敛到本人名下。
 * 保存带乐观锁 revision，每次写入记一条版本流水，超留存上限逻辑归档。
 */
public class McpServiceHubService {

    /** 连接测试握手协议版本。 */
    private static final String CONNECT_PROTOCOL_VERSION = "2025-06-18";
    private static final String CONNECT_TENANT_HEADER = "X-Tenant-Code";
    private static final Pattern CONNECT_HEADER_NAME =
            Pattern.compile("^[A-Za-z0-9!#$%&'*+.^_`|~-]{1,128}$");
    private static final Set<String> FORBIDDEN_CONNECT_HEADERS = new HashSet<String>(Arrays.asList(
            "host", "content-length", "transfer-encoding", "connection", "upgrade", "expect",
            "te", "trailer", "proxy-authorization", "proxy-connection", "keep-alive"));
    private static final int MAX_CONNECT_HEADERS = 64;
    private static final int MAX_CONNECT_HEADER_VALUE = 4096;

    private final McpRegistry registry;
    private final McpServiceDataService data;
    private final McpServiceVersionDataService versionData;
    private final ServiceHubCredentialCipher cipher;
    private final McpUpstreamAuth auth;
    private final ServiceHubToolRegistrar toolSource;
    private final McpUpstreamExecutor executor;
    private final JsonSchemaValidator schemaValidator = new JsonSchemaValidator();

    public McpServiceHubService(McpRegistry registry, McpServiceDataService data,
                                McpServiceVersionDataService versionData,
                                ServiceHubCredentialCipher cipher, McpUpstreamAuth auth,
                                ServiceHubToolRegistrar toolSource, McpUpstreamExecutor executor) {
        this.registry = registry;
        this.data = data;
        this.versionData = versionData;
        this.cipher = cipher;
        this.auth = auth;
        this.toolSource = toolSource;
        this.executor = executor;
    }

    /** 分页清单：卡片字段，不带配置体；无全量权限时收敛到本人名下。 */
    public ServicePage page(long current, long size, String keyword, String status,
                            ServiceHubCaller caller) {
        requirePrincipal(caller);
        check(current >= 1 && size >= 1 && size <= 100, ServiceHubStatusCode.PARAM_INVALID);
        check(status == null || StringUtils.hasText(status), ServiceHubStatusCode.PARAM_INVALID);
        String owner = caller.isTenantWide() ? null : caller.getActorId();
        Page<McpServiceEntity> page = data.page(caller.getTenant(), keyword, status, owner,
                current, size);
        List<ServiceInfo> records = new ArrayList<ServiceInfo>();
        for (McpServiceEntity row : page.getRecords()) {
            records.add(summary(row));
        }
        return new ServicePage(records, page.getTotal());
    }

    /** 详情：含草稿与发布快照两份配置；凭据只回鉴权方式与是否已配置。 */
    public ServiceInfo detail(String code, ServiceHubCaller caller) {
        requirePrincipal(caller);
        text(code, 64, true);
        McpServiceEntity row = data.byCode(caller.getTenant(), code, false);
        if (row == null) {
            throw new ServiceHubException(ServiceHubStatusCode.NOT_FOUND);
        }
        requireOwned(row, caller);
        return info(row, true);
    }

    /**
     * 保存草稿：create=true 新建（编码不得已存在），false 更新（必须已存在）。
     * 更新时携带详情返回的 revision：与库内不一致说明已被他人修改，拒绝覆盖。
     */
    @Transactional
    public ServiceInfo save(ServiceSaveParam param, boolean create, Long revision,
                            ServiceHubCaller caller) {
        requirePrincipal(caller);
        check(param != null && StringUtils.hasText(param.getCode()),
                ServiceHubStatusCode.PARAM_INVALID);
        String tenant = caller.getTenant();
        String actor = caller.getActorId();
        McpServiceEntity row = data.byCode(tenant, param.getCode().trim(), true);
        if (create) {
            check(row == null, ServiceHubStatusCode.CODE_EXISTS);
            check(!data.codeOccupied(tenant, param.getCode().trim()),
                    ServiceHubStatusCode.CODE_EXISTS);
            row = new McpServiceEntity();
            row.setTenantCode(tenant);
            row.setCode(param.getCode().trim());
            row.setStatus(McpServiceEntity.STATUS_DRAFT);
            row.setRevision(0);
            row.setCreateBy(actor);
            row.setCreateName(trimTo(caller.getActorName(), 100));
            row.setCreateTime(LocalDateTime.now());
        } else {
            check(row != null, ServiceHubStatusCode.NOT_FOUND);
            requireOwned(row, caller);
            check(revision == null || revision.intValue() == revisionOf(row),
                    ServiceHubStatusCode.REVISION_CONFLICT);
        }
        validateEgressAuthFields(param);
        Map<String, Object> config = draftConfig(param);
        List<Map<String, Object>> tools = new ArrayList<Map<String, Object>>();
        for (Object tool : elements(config.get("tools"))) {
            if (tool instanceof Map) {
                tools.add(castMap(tool));
            }
        }
        McpServiceConfigValidator.validateService(row.getCode(), param.getName(),
                param.getDescription(), param.getBaseUrl(), tools);
        checkToolNamesUnique(tenant, row.getCode(), toolNamesFromConfig(config),
                Collections.<String>emptySet());

        row.setName(param.getName().trim());
        row.setDescription(empty(param.getDescription()));
        String configJson = Wire.write(config);
        row.setDraftConfig(configJson);
        row.setUpdateTime(LocalDateTime.now());
        row.setUpdateBy(actor);
        applyAuth(row, param);
        Integer expected = create ? null : revisionOf(row);
        boolean saved = data.save(row, expected);
        check(saved, ServiceHubStatusCode.REVISION_CONFLICT);
        row.setRevision(create ? 0 : expected + 1);
        recordVersion(caller, row.getCode(), configJson, McpServiceVersionEntity.ACTION_SAVE,
                null);
        return info(row, true);
    }

    /**
     * 发布 = 校验草稿 + 快照拷入 + 状态翻 PUBLISHED + 落一条版本流水；提交后刷新注册表。
     * 停用态服务发布只更新快照并保持 DISABLED，需另行「启用」才对消费者生效。
     */
    @Transactional
    public ServiceInfo publish(String code, String remark, ServiceHubCaller caller) {
        requirePrincipal(caller);
        text(code, 64, true);
        String tenant = caller.getTenant();
        McpServiceEntity row = data.byCode(tenant, code, true);
        check(row != null, ServiceHubStatusCode.NOT_FOUND);
        requireOwned(row, caller);
        Map<String, Object> config = parse(row.getDraftConfig());
        check(config != null, ServiceHubStatusCode.CONFIG_INVALID, "草稿配置不是合法 JSON 对象");
        McpServiceConfigValidator.validateConfig(config,
                injectNames(McpAuthType.of(row), config));
        validateAuthForPublish(row);
        checkToolNamesUnique(tenant, code, toolNames(row.getDraftConfig()),
                Collections.<String>emptySet());
        String status = McpServiceEntity.STATUS_DISABLED.equals(row.getStatus())
                ? McpServiceEntity.STATUS_DISABLED : McpServiceEntity.STATUS_PUBLISHED;
        LocalDateTime now = LocalDateTime.now();
        data.changeStatus(tenant, code, status, row.getDraftConfig(), now, caller.getActorId());
        recordVersion(caller, code, row.getDraftConfig(),
                McpServiceVersionEntity.ACTION_PUBLISH, remark);
        row.setStatus(status);
        row.setPublishedConfig(row.getDraftConfig());
        row.setPublishTime(now);
        row.setRevision(revisionOf(row) + 1);
        refreshAfterCommit();
        return info(row, true);
    }

    /** 停用：工具从 tools/list 消失，配置保留；操作入流水。 */
    @Transactional
    public void disable(String code, ServiceHubCaller caller) {
        requirePrincipal(caller);
        text(code, 64, true);
        String tenant = caller.getTenant();
        McpServiceEntity row = data.byCode(tenant, code, true);
        check(row != null, ServiceHubStatusCode.NOT_FOUND);
        requireOwned(row, caller);
        check(!McpServiceEntity.STATUS_DISABLED.equals(row.getStatus()),
                ServiceHubStatusCode.PARAM_INVALID);
        data.changeStatus(tenant, code, McpServiceEntity.STATUS_DISABLED, null, null,
                caller.getActorId());
        recordVersion(caller, code, snapshotOf(row),
                McpServiceVersionEntity.ACTION_DISABLE, null);
        refreshAfterCommit();
    }

    /** 启用：仅停用态可恢复为已发布，快照为空时拒绝；同名工具可能已被他处占用，先复检。 */
    @Transactional
    public void enable(String code, ServiceHubCaller caller) {
        requirePrincipal(caller);
        text(code, 64, true);
        String tenant = caller.getTenant();
        McpServiceEntity row = data.byCode(tenant, code, true);
        check(row != null, ServiceHubStatusCode.NOT_FOUND);
        requireOwned(row, caller);
        check(McpServiceEntity.STATUS_DISABLED.equals(row.getStatus()),
                ServiceHubStatusCode.PARAM_INVALID);
        check(StringUtils.hasText(row.getPublishedConfig()), ServiceHubStatusCode.NOT_PUBLISHED);
        checkToolNamesUnique(tenant, code, toolNames(row.getPublishedConfig()),
                Collections.<String>emptySet());
        data.changeStatus(tenant, code, McpServiceEntity.STATUS_PUBLISHED, null, null,
                caller.getActorId());
        recordVersion(caller, code, row.getPublishedConfig(),
                McpServiceVersionEntity.ACTION_ENABLE, null);
        refreshAfterCommit();
    }

    /** 删除：逻辑删除后工具立即下线；操作入流水留痕。 */
    @Transactional
    public void delete(String code, ServiceHubCaller caller) {
        requirePrincipal(caller);
        text(code, 64, true);
        String tenant = caller.getTenant();
        McpServiceEntity row = data.byCode(tenant, code, true);
        check(row != null, ServiceHubStatusCode.NOT_FOUND);
        requireOwned(row, caller);
        recordVersion(caller, code, snapshotOf(row),
                McpServiceVersionEntity.ACTION_DELETE, null);
        data.softDelete(tenant, code, caller.getActorId());
        refreshAfterCommit();
    }

    /** 回收站：逻辑删除的服务清单（新删在前），归属口径与分页清单一致。 */
    public List<ServiceInfo> recycleBin(ServiceHubCaller caller) {
        requirePrincipal(caller);
        String owner = caller.isTenantWide() ? null : caller.getActorId();
        List<ServiceInfo> result = new ArrayList<ServiceInfo>();
        for (McpServiceEntity row : data.listDeleted(caller.getTenant(), owner)) {
            result.add(summary(row));
        }
        return result;
    }

    /** 从回收站恢复：回到删除前状态；工具名被他处占用时拒绝，恢复后刷新注册表。 */
    @Transactional
    public ServiceInfo restore(String code, ServiceHubCaller caller) {
        requirePrincipal(caller);
        text(code, 64, true);
        String tenant = caller.getTenant();
        McpServiceEntity row = data.findDeletedByCode(tenant, code, true);
        check(row != null, ServiceHubStatusCode.NOT_FOUND);
        requireOwned(row, caller);
        String snapshot = snapshotOf(row);
        checkToolNamesUnique(tenant, code, toolNames(snapshot),
                Collections.<String>emptySet());
        boolean restored = data.restore(tenant, code, caller.getActorId());
        check(restored, ServiceHubStatusCode.NOT_FOUND);
        recordVersion(caller, code, snapshot, McpServiceVersionEntity.ACTION_RESTORE, null);
        row.setUpdateBy(caller.getActorId());
        row.setUpdateTime(LocalDateTime.now());
        row.setRevision(revisionOf(row) + 1);
        refreshAfterCommit();
        return info(row, true);
    }

    /**
     * 复制服务：同一租户内新建草稿副本，编码/名称可换；鉴权密文一并复制。
     * 副本工具名自动追加后缀重命名（避开全局已占用名），复制后可直接发布。
     */
    @Transactional
    public ServiceInfo clone(String sourceCode, String code, String name,
                             ServiceHubCaller caller) {
        requirePrincipal(caller);
        text(sourceCode, 64, true);
        text(code, 64, true);
        McpServiceConfigValidator.validateCode(code.trim());
        String tenant = caller.getTenant();
        McpServiceEntity source = data.byCode(tenant, sourceCode.trim(), false);
        check(source != null, ServiceHubStatusCode.NOT_FOUND);
        requireOwned(source, caller);
        check(!data.codeExists(tenant, code.trim()), ServiceHubStatusCode.CODE_EXISTS);
        check(!data.codeOccupied(tenant, code.trim()), ServiceHubStatusCode.CODE_EXISTS);
        String config = StringUtils.hasText(source.getDraftConfig())
                ? source.getDraftConfig() : source.getPublishedConfig();
        check(StringUtils.hasText(config), ServiceHubStatusCode.CONFIG_INVALID,
                "源服务没有可复制的配置");
        config = renameClonedTools(config);
        checkToolNamesUnique(tenant, code.trim(), toolNames(config),
                Collections.<String>emptySet());
        String targetName = StringUtils.hasText(name) ? name.trim() : source.getName() + "-副本";
        LocalDateTime now = LocalDateTime.now();
        McpServiceEntity copy = new McpServiceEntity();
        copy.setTenantCode(tenant);
        copy.setCode(code.trim());
        copy.setName(trimTo(targetName, 100));
        copy.setDescription(source.getDescription());
        copy.setCreateName(trimTo(caller.getActorName(), 100));
        copy.setStatus(McpServiceEntity.STATUS_DRAFT);
        copy.setRevision(0);
        copy.setAuthType(source.getAuthType());
        copy.setDraftConfig(config);
        copy.setCreateBy(caller.getActorId());
        copy.setUpdateBy(caller.getActorId());
        copy.setCreateTime(now);
        copy.setUpdateTime(now);
        // 密文 AAD 绑定服务编码，副本必须用新编码重新加密，否则发布时无法解密
        if (StringUtils.hasText(source.getCookieCipher())) {
            cipher.encrypt(copy, cipher.decrypt(source));
        }
        data.save(copy, null);
        recordVersion(caller, copy.getCode(), config, McpServiceVersionEntity.ACTION_CLONE,
                trimTo("复制自 " + source.getCode(), 200));
        return info(copy, true);
    }

    /**
     * 版本与操作流水：发布/回滚/保存/停用/启用/删除同源，新在前；
     * 当前线上版本 = 最新一条 PUBLISH/ROLLBACK，只有生效过的快照可作为回滚目标。
     * 早于版本表发布的存量服务没有 PUBLISH 快照时，按当前发布快照补写一条真实
     * PUBLISH 版本行（幂等），此后对比/回滚与普通版本一致可用。
     */
    @Transactional
    public List<ServiceVersionInfo> versions(String code, ServiceHubCaller caller) {
        requirePrincipal(caller);
        text(code, 64, true);
        McpServiceEntity row = data.byCode(caller.getTenant(), code, false);
        check(row != null, ServiceHubStatusCode.NOT_FOUND);
        requireOwned(row, caller);
        List<McpServiceVersionEntity> rows = loadVersionRows(caller, code, row);
        List<ServiceVersionInfo> result = new ArrayList<ServiceVersionInfo>();
        Long currentId = null;
        for (McpServiceVersionEntity item : rows) {
            if (McpServiceVersionEntity.rollbackableAction(item.getAction())) {
                currentId = item.getId();
                break;
            }
        }
        for (McpServiceVersionEntity item : rows) {
            boolean current = item.getId() != null && item.getId().equals(currentId);
            ServiceVersionInfo info = versionInfo(item, current);
            info.setRollbackable(!current
                    && McpServiceVersionEntity.rollbackableAction(item.getAction()));
            result.add(info);
        }
        return result;
    }

    /** 在线版本超留存上限后归档的旧流水；归档行不可作为当前版本，但仍可参与对比/回滚与导出。 */
    @Transactional
    public List<ServiceVersionInfo> archivedVersions(String code, ServiceHubCaller caller) {
        requirePrincipal(caller);
        text(code, 64, true);
        McpServiceEntity row = data.byCode(caller.getTenant(), code, false);
        check(row != null, ServiceHubStatusCode.NOT_FOUND);
        requireOwned(row, caller);
        List<McpServiceVersionEntity> rows = versionData.listArchived(caller.getTenant(), code);
        List<ServiceVersionInfo> result = new ArrayList<ServiceVersionInfo>();
        for (McpServiceVersionEntity item : rows) {
            ServiceVersionInfo info = versionInfo(item, false);
            info.setRollbackable(McpServiceVersionEntity.rollbackableAction(item.getAction()));
            result.add(info);
        }
        return result;
    }

    /** 版本留存导出：在线版本 + 归档版本完整流水与配置快照，按版本序号新在前。 */
    @Transactional
    public ServiceVersionExport exportVersions(String code, ServiceHubCaller caller) {
        requirePrincipal(caller);
        text(code, 64, true);
        String tenant = caller.getTenant();
        McpServiceEntity row = data.byCode(tenant, code, false);
        check(row != null, ServiceHubStatusCode.NOT_FOUND);
        requireOwned(row, caller);
        List<McpServiceVersionEntity> active = loadVersionRows(caller, code, row);
        List<McpServiceVersionEntity> archived = versionData.listArchived(tenant, code);
        Long currentId = null;
        for (McpServiceVersionEntity item : active) {
            if (McpServiceVersionEntity.rollbackableAction(item.getAction())) {
                currentId = item.getId();
                break;
            }
        }
        List<McpServiceVersionEntity> all =
                new ArrayList<McpServiceVersionEntity>(active.size() + archived.size());
        all.addAll(active);
        all.addAll(archived);
        all.sort(VERSION_ORDER);
        ServiceVersionExport export = new ServiceVersionExport();
        export.setServiceCode(row.getCode());
        export.setServiceName(row.getName());
        export.setRetentionLimit(versionData.retentionLimit());
        export.setActiveCount(active.size());
        export.setArchivedCount(archived.size());
        export.setExportedAt(LocalDateTime.now());
        List<ServiceVersionExport.VersionItem> items =
                new ArrayList<ServiceVersionExport.VersionItem>();
        for (McpServiceVersionEntity item : all) {
            ServiceVersionExport.VersionItem exportItem = new ServiceVersionExport.VersionItem();
            boolean current = item.getId() != null && item.getId().equals(currentId);
            exportItem.setId(item.getId());
            exportItem.setVersion(item.getVersion());
            exportItem.setVersionNo(item.getVersionNo());
            exportItem.setAction(item.getAction());
            exportItem.setRemark(item.getRemark());
            exportItem.setToolCount(item.getToolCount() == null ? 0 : item.getToolCount());
            exportItem.setOperator(item.getOperatorName());
            exportItem.setPublishTime(item.getCreateTime());
            exportItem.setCurrent(current);
            exportItem.setRollbackable(!current
                    && McpServiceVersionEntity.rollbackableAction(item.getAction()));
            exportItem.setArchived(Integer.valueOf(1).equals(item.getIsDeleted()));
            exportItem.setConfigSnapshot(parse(item.getConfigSnapshot()));
            items.add(exportItem);
        }
        export.setVersions(items);
        return export;
    }

    private List<McpServiceVersionEntity> loadVersionRows(ServiceHubCaller caller, String code,
                                                          McpServiceEntity row) {
        String tenant = caller.getTenant();
        List<McpServiceVersionEntity> rows = versionData.list(tenant, code);
        if (!hasRollbackableVersion(rows) && row.getPublishTime() != null
                && StringUtils.hasText(row.getPublishedConfig())) {
            // 锁行并二次确认，避免并发请求重复回填
            McpServiceEntity locked = data.byCode(tenant, code, true);
            check(locked != null, ServiceHubStatusCode.NOT_FOUND);
            rows = versionData.list(tenant, code);
            if (!hasRollbackableVersion(rows) && locked.getPublishTime() != null
                    && StringUtils.hasText(locked.getPublishedConfig())) {
                backfillLegacyVersion(caller, locked);
                rows = versionData.list(tenant, code);
            }
        }
        return rows;
    }

    private static final Comparator<McpServiceVersionEntity> VERSION_ORDER =
            new Comparator<McpServiceVersionEntity>() {
                @Override
                public int compare(McpServiceVersionEntity a, McpServiceVersionEntity b) {
                    Integer va = a.getVersionNo();
                    Integer vb = b.getVersionNo();
                    int cmp;
                    if (va == null) {
                        cmp = vb == null ? 0 : 1;
                    } else if (vb == null) {
                        cmp = -1;
                    } else {
                        cmp = vb.compareTo(va);
                    }
                    if (cmp != 0) {
                        return cmp;
                    }
                    Long ia = a.getId();
                    Long ib = b.getId();
                    if (ia == null) {
                        return ib == null ? 0 : 1;
                    }
                    if (ib == null) {
                        return -1;
                    }
                    return ib.compareTo(ia);
                }
            };

    private static boolean hasRollbackableVersion(List<McpServiceVersionEntity> rows) {
        for (McpServiceVersionEntity item : rows) {
            if (McpServiceVersionEntity.rollbackableAction(item.getAction())) {
                return true;
            }
        }
        return false;
    }

    /** 存量服务版本回填：以当前发布快照补一条 PUBLISH 行，时间与操作人沿用服务发布信息。 */
    private void backfillLegacyVersion(ServiceHubCaller caller, McpServiceEntity row) {
        String snapshot = row.getPublishedConfig();
        String tenant = caller.getTenant();
        String operatorId = row.getUpdateBy() != null ? row.getUpdateBy() : row.getCreateBy();
        McpServiceVersionEntity record = new McpServiceVersionEntity();
        record.setTenantCode(tenant);
        record.setServiceCode(row.getCode());
        record.setVersion(stamp(snapshot));
        record.setVersionNo(versionData.nextVersionNo(tenant, row.getCode()));
        record.setAction(McpServiceVersionEntity.ACTION_PUBLISH);
        record.setRemark("存量发布快照回填");
        record.setConfigSnapshot(snapshot);
        record.setToolCount(toolCount(snapshot));
        record.setOperatorId(operatorId != null ? operatorId : caller.getActorId());
        record.setOperatorName(StringUtils.hasText(row.getCreateName())
                ? row.getCreateName() : trimTo(caller.getActorName(), 100));
        record.setCreateBy(operatorId != null ? operatorId : caller.getActorId());
        record.setUpdateBy(operatorId != null ? operatorId : caller.getActorId());
        record.setCreateTime(row.getPublishTime());
        record.setUpdateTime(row.getPublishTime());
        versionData.insert(record);
    }

    /**
     * 回滚：历史发布快照重新生效并记一条回滚流水；当前版本与操作记录拒绝回滚。
     * 快照同时写回草稿与发布快照，避免「回滚后再发布把旧草稿推上线」；
     * 停用态服务保持停用，仅更新快照。
     */
    @Transactional
    public void rollback(String code, Long versionId, String remark, ServiceHubCaller caller) {
        requirePrincipal(caller);
        text(code, 64, true);
        check(versionId != null && versionId > 0, ServiceHubStatusCode.PARAM_INVALID);
        String tenant = caller.getTenant();
        McpServiceEntity row = data.byCode(tenant, code, true);
        check(row != null, ServiceHubStatusCode.NOT_FOUND);
        requireOwned(row, caller);
        McpServiceVersionEntity target = versionData.byId(tenant, code, versionId);
        check(target != null, ServiceHubStatusCode.VERSION_NOT_FOUND);
        check(McpServiceVersionEntity.rollbackableAction(target.getAction()),
                ServiceHubStatusCode.VERSION_NOT_ROLLBACKABLE);
        List<McpServiceVersionEntity> history = versionData.list(tenant, code);
        for (McpServiceVersionEntity item : history) {
            if (McpServiceVersionEntity.rollbackableAction(item.getAction())) {
                check(!item.getId().equals(target.getId()),
                        ServiceHubStatusCode.ROLLBACK_CURRENT);
                break;
            }
        }
        check(StringUtils.hasText(target.getConfigSnapshot()),
                ServiceHubStatusCode.NOT_PUBLISHED);
        data.resetToSnapshot(tenant, code, target.getConfigSnapshot(), LocalDateTime.now(),
                caller.getActorId());
        recordVersion(caller, code, target.getConfigSnapshot(),
                McpServiceVersionEntity.ACTION_ROLLBACK, remark);
        refreshAfterCommit();
    }

    /** 版本对比：所选历史快照 vs 当前线上快照。 */
    public VersionDiffInfo versionDiff(String code, Long versionId, ServiceHubCaller caller) {
        return versionDiff(code, versionId, null, caller);
    }

    /**
     * 版本对比：所选历史快照 vs 当前线上快照；compareVersionId 非空时 vs 指定历史快照。
     * 按工具名列出新增/移除/变化，并按快照顺序返回差异明细。
     */
    public VersionDiffInfo versionDiff(String code, Long versionId, Long compareVersionId,
                                       ServiceHubCaller caller) {
        requirePrincipal(caller);
        text(code, 64, true);
        check(versionId != null && versionId > 0, ServiceHubStatusCode.PARAM_INVALID);
        String tenant = caller.getTenant();
        McpServiceEntity row = data.byCode(tenant, code, false);
        check(row != null, ServiceHubStatusCode.NOT_FOUND);
        requireOwned(row, caller);
        McpServiceVersionEntity target = versionData.byId(tenant, code, versionId);
        check(target != null, ServiceHubStatusCode.VERSION_NOT_FOUND);
        VersionDiffInfo diff = new VersionDiffInfo();
        Map<String, Object> current;
        if (compareVersionId != null) {
            check(compareVersionId > 0, ServiceHubStatusCode.PARAM_INVALID);
            McpServiceVersionEntity compare = versionData.byId(tenant, code, compareVersionId);
            check(compare != null, ServiceHubStatusCode.VERSION_NOT_FOUND);
            current = parse(compare.getConfigSnapshot());
            diff.setAfterVersionId(compare.getId());
            diff.setAfterVersionNo(compare.getVersionNo());
            diff.setAfterVersion(compare.getVersion());
            diff.setAfterAction(compare.getAction());
        } else {
            current = parse(row.getPublishedConfig());
        }
        check(current != null, ServiceHubStatusCode.NOT_PUBLISHED);
        Map<String, Object> before = parse(target.getConfigSnapshot());
        check(before != null, ServiceHubStatusCode.NOT_PUBLISHED);

        diff.setVersionId(target.getId());
        diff.setVersionNo(target.getVersionNo());
        diff.setVersion(target.getVersion());
        diff.setRemark(target.getRemark());
        diff.setAction(target.getAction());
        diff.setBaseUrlBefore(text(before.get("baseUrl")));
        diff.setBaseUrlAfter(text(current.get("baseUrl")));
        diff.setToolCountBefore(elements(before.get("tools")).size());
        diff.setToolCountAfter(elements(current.get("tools")).size());
        Map<String, Map<String, Object>> beforeTools = toolsByName(before);
        Map<String, Map<String, Object>> afterTools = toolsByName(current);
        Set<String> ordered = new LinkedHashSet<String>(beforeTools.keySet());
        ordered.addAll(afterTools.keySet());
        List<VersionDiffInfo.ToolDiff> tools = new ArrayList<VersionDiffInfo.ToolDiff>();
        for (String name : ordered) {
            Map<String, Object> oldTool = beforeTools.get(name);
            Map<String, Object> newTool = afterTools.get(name);
            VersionDiffInfo.ToolDiff toolDiff = new VersionDiffInfo.ToolDiff();
            toolDiff.setName(name);
            toolDiff.setBefore(oldTool);
            toolDiff.setAfter(newTool);
            if (oldTool == null) {
                toolDiff.setChange("ADDED");
            } else if (newTool == null) {
                toolDiff.setChange("REMOVED");
            } else if (oldTool.equals(newTool)) {
                toolDiff.setChange("SAME");
            } else {
                toolDiff.setChange("CHANGED");
            }
            tools.add(toolDiff);
        }
        diff.setTools(tools);
        return diff;
    }

    /** 在线调试：usePublished=true 时用当前发布快照，否则草稿；与 tools/call 同口径过 schema 校验。 */
    public DebugInfo debug(String code, String toolName, Map<String, Object> arguments,
                           boolean usePublished, ServiceHubCaller caller) {
        requirePrincipal(caller);
        text(code, 64, true);
        text(toolName, 64, true);
        McpServiceEntity row = data.byCode(caller.getTenant(), code, false);
        if (row == null) {
            throw new ServiceHubException(ServiceHubStatusCode.NOT_FOUND);
        }
        requireOwned(row, caller);
        Map<String, Object> config = parse(usePublished
                ? row.getPublishedConfig() : row.getDraftConfig());
        if (config == null) {
            return new DebugInfo(0, null, false, usePublished
                    ? "尚未发布或发布快照不是合法 JSON 对象，无法调试线上版本"
                    : "草稿配置不是合法 JSON 对象");
        }
        McpUpstreamAuth.StoredAuth stored;
        try {
            stored = auth.resolve(row);
        } catch (ServiceHubException e) {
            return new DebugInfo(0, null, false, e.getMessage());
        }
        return exchangeTool(config, toolName, arguments, row.getTenantCode(), row.getCode(),
                stored, true);
    }

    /** 草稿调试：新建页尚未落库时，用表单当前配置真实试调一次上游，凭据走表单明文。 */
    public DebugInfo debugDraft(ServiceSaveParam param, String toolName,
                                Map<String, Object> arguments, ServiceHubCaller caller) {
        requirePrincipal(caller);
        check(param != null && StringUtils.hasText(param.getBaseUrl()),
                ServiceHubStatusCode.PARAM_INVALID);
        text(param.getBaseUrl().trim(), 1024, true);
        text(toolName, 64, true);
        McpUpstreamAuth.StoredAuth stored;
        try {
            stored = auth.resolveDraft(param);
        } catch (ServiceHubException e) {
            return new DebugInfo(0, null, false, e.getMessage());
        }
        return exchangeTool(draftConfig(param), toolName, arguments, caller.getTenant(),
                "draft", stored, false);
    }

    private DebugInfo exchangeTool(Map<String, Object> config, String toolName,
                                   Map<String, Object> arguments, String tenantCode,
                                   String serviceCode, McpUpstreamAuth.StoredAuth stored,
                                   boolean useCache) {
        Map<String, Object> tool = findTool(config, toolName);
        if (tool == null) {
            return new DebugInfo(0, null, false, "工具不存在：" + toolName);
        }
        Map<String, Object> effectiveArgs = arguments == null
                ? new LinkedHashMap<String, Object>() : arguments;
        Object schema = tool.get("schema");
        if (schema instanceof Map) {
            try {
                List<String> violations = schemaValidator.validate(schema,
                        Wire.toPlain(effectiveArgs));
                if (!violations.isEmpty()) {
                    return new DebugInfo(0, null, false, "参数校验未通过：" + join(violations));
                }
            } catch (IllegalArgumentException e) {
                return new DebugInfo(0, null, false, "参数校验未通过：" + e.getMessage());
            }
        }
        try {
            UpstreamResult result = auth.exchange(executor, config, tool, effectiveArgs,
                    tenantCode, serviceCode, stored, useCache);
            if (result == null) {
                return new DebugInfo(0, null, false, "上游调用失败：网络错误或超时");
            }
            return new DebugInfo(result.getStatus(), result.getBody(), result.isTruncated(), null);
        } catch (IOException e) {
            return new DebugInfo(0, null, false, "上游调用失败：网络错误或超时");
        } catch (IllegalArgumentException e) {
            return new DebugInfo(0, null, false, e.getMessage());
        } catch (ServiceHubException e) {
            return new DebugInfo(0, null, false, e.getMessage());
        }
    }

    /**
     * 连接测试：把调试页的客户端配置（URL+请求头）当真客户端，服务端回环发起
     * initialize → notifications/initialized → tools/list 三步握手；「已连接」以真实应答为准。
     */
    public ConnectInfo connectTest(String url, Map<String, String> headers,
                                   ServiceHubCaller caller) {
        requirePrincipal(caller);
        String target = url == null ? "" : url.trim();
        check(StringUtils.hasText(target) && (target.startsWith("http://")
                || target.startsWith("https://")), ServiceHubStatusCode.PARAM_INVALID);
        try {
            executor.validateEgress(target);
        } catch (IllegalArgumentException e) {
            throw new ServiceHubException(ServiceHubStatusCode.CONFIG_INVALID.getCode(),
                    e.getMessage());
        }
        Map<String, String> requestHeaders = new LinkedHashMap<String, String>();
        if (headers != null) {
            for (Map.Entry<String, String> header : headers.entrySet()) {
                if (header.getKey() == null || header.getValue() == null
                        || !StringUtils.hasText(header.getKey())) {
                    continue;
                }
                String name = header.getKey().trim();
                // 下划线前缀是本产品声明的非标准扩展字段，不是 HTTP 头
                if (name.startsWith("_")) {
                    continue;
                }
                if (!CONNECT_HEADER_NAME.matcher(name).matches()) {
                    throw new ServiceHubException(ServiceHubStatusCode.CONFIG_INVALID.getCode(),
                            "请求头名不合法: " + name);
                }
                if (FORBIDDEN_CONNECT_HEADERS.contains(name.toLowerCase(Locale.ROOT))) {
                    throw new ServiceHubException(ServiceHubStatusCode.CONFIG_INVALID.getCode(),
                            "不允许自定义请求头: " + name);
                }
                String value = header.getValue();
                if (value.length() > MAX_CONNECT_HEADER_VALUE || hasHeaderControlChar(value)) {
                    throw new ServiceHubException(ServiceHubStatusCode.CONFIG_INVALID.getCode(),
                            "请求头值不得包含控制字符且不超过 4096 字: " + name);
                }
                if (requestHeaders.size() >= MAX_CONNECT_HEADERS) {
                    throw new ServiceHubException(ServiceHubStatusCode.CONFIG_INVALID.getCode(),
                            "自定义请求头不得超过 " + MAX_CONNECT_HEADERS + " 个");
                }
                requestHeaders.put(name, value);
            }
        }
        requestHeaders.put(CONNECT_TENANT_HEADER, caller.getTenant());

        Map<String, Object> initialize = new LinkedHashMap<String, Object>();
        initialize.put("jsonrpc", "2.0");
        initialize.put("id", Integer.valueOf(1));
        initialize.put("method", "initialize");
        Map<String, Object> params = new LinkedHashMap<String, Object>();
        params.put("protocolVersion", CONNECT_PROTOCOL_VERSION);
        params.put("capabilities", new LinkedHashMap<String, Object>());
        Map<String, Object> clientInfo = new LinkedHashMap<String, Object>();
        clientInfo.put("name", "z-mcp-hub");
        clientInfo.put("version", "connect-test");
        params.put("clientInfo", clientInfo);
        initialize.put("params", params);
        UpstreamResult init;
        try {
            init = executor.postJson(target, requestHeaders, bytes(initialize));
        } catch (IOException e) {
            return connectFail(0, "网络错误或连接超时，无法访问该地址");
        }
        String statusProblem = handshakeProblem(init.getStatus());
        if (statusProblem != null) {
            return connectFail(init.getStatus(), "initialize " + statusProblem);
        }
        Map<String, Object> initBody = parseReply(init.getBody());
        if (initBody == null) {
            return connectFail(init.getStatus(), "响应不是有效的 MCP 报文");
        }
        String initError = protocolError(initBody);
        if (initError != null) {
            return connectFail(init.getStatus(), "initialize 失败：" + initError);
        }
        Object initResultNode = initBody.get("result");
        String protocolVersion = textOr(Wire.get(initResultNode, "protocolVersion"),
                CONNECT_PROTOCOL_VERSION);
        Object serverInfo = Wire.get(initResultNode, "serverInfo");
        String serverName = textOr(Wire.get(serverInfo, "name"), "");
        String serverVersion = textOr(Wire.get(serverInfo, "version"), "");

        Map<String, Object> notified = new LinkedHashMap<String, Object>();
        notified.put("jsonrpc", "2.0");
        notified.put("method", "notifications/initialized");
        UpstreamResult note;
        try {
            note = executor.postJson(target, requestHeaders, bytes(notified));
        } catch (IOException e) {
            return connectFail(0, "网络错误或连接超时，无法访问该地址");
        }
        if (note.getStatus() >= 400) {
            return connectFail(note.getStatus(), "initialized 通知失败：HTTP " + note.getStatus());
        }

        Map<String, String> listHeaders = new LinkedHashMap<String, String>(requestHeaders);
        listHeaders.put("MCP-Protocol-Version", protocolVersion);
        Map<String, Object> list = new LinkedHashMap<String, Object>();
        list.put("jsonrpc", "2.0");
        list.put("id", Integer.valueOf(2));
        list.put("method", "tools/list");
        list.put("params", new LinkedHashMap<String, Object>());
        UpstreamResult tools;
        try {
            tools = executor.postJson(target, listHeaders, bytes(list));
        } catch (IOException e) {
            return connectFail(0, "网络错误或连接超时，无法访问该地址");
        }
        String listProblem = handshakeProblem(tools.getStatus());
        if (listProblem != null) {
            return connectFail(tools.getStatus(), "tools/list " + listProblem);
        }
        Map<String, Object> listBody = parseReply(tools.getBody());
        if (listBody == null) {
            return connectFail(tools.getStatus(), "响应不是有效的 MCP 报文");
        }
        String listError = protocolError(listBody);
        if (listError != null) {
            return connectFail(tools.getStatus(), "tools/list 失败：" + listError);
        }
        int toolCount = elements(Wire.get(listBody.get("result"), "tools")).size();
        return new ConnectInfo(true, tools.getStatus(), protocolVersion, serverName,
                serverVersion, toolCount, null);
    }

    /** 握手各步骤共用的状态码判读；返回 null 表示可继续解析应答。 */
    private String handshakeProblem(int status) {
        if (status == 401 || status == 403) {
            return "鉴权失败：AK 缺失、无效或无权访问该服务（HTTP " + status + "）";
        }
        if (status == 404) {
            return "地址不存在（HTTP 404），请核对 MCP 端点路径";
        }
        if (status != 200) {
            return "握手失败：HTTP " + status;
        }
        return null;
    }

    private Map<String, Object> parseReply(String body) {
        if (!StringUtils.hasText(body)) {
            return null;
        }
        return Wire.toMap(Wire.read(body));
    }

    private String protocolError(Map<String, Object> body) {
        Object error = body.get("error");
        if (error instanceof Map) {
            return textOr(((Map<?, ?>) error).get("message"), "MCP 协议错误");
        }
        return null;
    }

    private ConnectInfo connectFail(int status, String message) {
        return new ConnectInfo(false, status, null, null, null, 0, message);
    }

    /**
     * 鉴权保存：类型不变且未给新凭据时保留原密文；切换类型或首次配置必须给匹配凭据；
     * 无鉴权清空密文三列。凭据以 JSON 整体加密落密文列，与 draft/published 快照解耦。
     */
    private void applyAuth(McpServiceEntity row, ServiceSaveParam param) {
        String requested = StringUtils.hasText(param.getAuthType())
                ? param.getAuthType().trim() : null;
        check(requested == null || McpAuthType.valid(requested),
                ServiceHubStatusCode.PARAM_INVALID);
        String current = McpAuthType.of(row);
        String type;
        if (requested != null) {
            type = requested;
        } else if (StringUtils.hasText(param.getCookie())) {
            type = McpAuthType.COOKIE;
        } else if (param.isClearCredential() || param.isClearCookie()) {
            type = McpAuthType.NONE;
        } else {
            type = current;
        }
        if (McpAuthType.NONE.equals(type)) {
            row.setCookieCipher(null);
            row.setCookieIv(null);
            row.setCookieKeyVersion(null);
            row.setAuthType(McpAuthType.NONE);
            return;
        }
        McpCredential fresh = freshCredential(type, param);
        if (fresh != null) {
            cipher.encrypt(row, fresh.toJson());
            row.setAuthType(type);
            return;
        }
        if (type.equals(current) && StringUtils.hasText(row.getCookieCipher())) {
            row.setAuthType(type);
            return;
        }
        throw new ServiceHubException(ServiceHubStatusCode.AUTH_CREDENTIAL_REQUIRED);
    }

    /** 表单里针对目标类型给出的新凭据；什么都没填返回 null，账号密码必须成对。 */
    private McpCredential freshCredential(String type, ServiceSaveParam param) {
        if (McpAuthType.COOKIE.equals(type)) {
            return StringUtils.hasText(param.getCookie())
                    ? McpCredential.cookie(param.getCookie().trim()) : null;
        }
        if (McpAuthType.PASSWORD.equals(type)) {
            boolean hasAccount = StringUtils.hasText(param.getAccountNo());
            boolean hasPassword = StringUtils.hasText(param.getPassword());
            if (!hasAccount && !hasPassword) {
                return null;
            }
            check(hasAccount && hasPassword, ServiceHubStatusCode.AUTH_CREDENTIAL_REQUIRED);
            return McpCredential.password(param.getAccountNo().trim(), param.getPassword());
        }
        if (McpAuthType.AK.equals(type)) {
            return StringUtils.hasText(param.getAk())
                    ? McpCredential.ak(param.getAk().trim()) : null;
        }
        throw new ServiceHubException(ServiceHubStatusCode.PARAM_INVALID);
    }

    /** 发布前复检：鉴权方式非 none 时必须有可用的同类型凭据，避免带病上线。 */
    private void validateAuthForPublish(McpServiceEntity row) {
        String type = McpAuthType.of(row);
        if (McpAuthType.NONE.equals(type)) {
            return;
        }
        check(StringUtils.hasText(row.getCookieCipher()),
                ServiceHubStatusCode.AUTH_CREDENTIAL_REQUIRED);
        McpCredential credential = McpCredential.parse(cipher.decrypt(row));
        check(credential != null && type.equals(credential.getType()) && credential.isComplete(),
                ServiceHubStatusCode.AUTH_CREDENTIAL_REQUIRED);
    }

    /** 出栈鉴权展示字段（仅 ak 模式生效）：头名须为合法 HTTP 头名，模板限长且禁换行防头注入。 */
    private static void validateEgressAuthFields(ServiceSaveParam param) {
        String header = trimOrNull(param.getAuthHeader());
        if (header != null && !Pattern.matches("^[A-Za-z0-9-]{1,64}$", header)) {
            throw new ServiceHubException(ServiceHubStatusCode.CONFIG_INVALID.getCode(),
                    "出栈鉴权请求头名须为字母数字/中划线，长度 1-64");
        }
        String template = trimOrNull(param.getAuthValueTemplate());
        if (template != null && (template.length() > 512
                || template.indexOf('\n') >= 0 || template.indexOf('\r') >= 0)) {
            throw new ServiceHubException(ServiceHubStatusCode.CONFIG_INVALID.getCode(),
                    "出栈鉴权值模板不超过 512 字且不得包含换行");
        }
    }

    /** 出栈身份注入源名：与 McpUpstreamAuth 合并进报文参数的保留名同源，发布校验放行 ${名字}。 */
    private static List<String> injectNames(String authType, Map<String, Object> config) {
        if (McpAuthType.AK.equals(authType)) {
            return Collections.singletonList(McpUpstreamAuth.akHeaderName(config));
        }
        if (McpAuthType.COOKIE.equals(authType)) {
            return Collections.singletonList("cookie");
        }
        if (McpAuthType.PASSWORD.equals(authType)) {
            return Collections.singletonList("session");
        }
        return Collections.emptyList();
    }

    /**
     * 草稿配置：扁平形态 {baseUrl, authHeader?, authValueTemplate?, tools:[{name,description,
     * schema,method,path,query,headers,body}]}。
     */
    private Map<String, Object> draftConfig(ServiceSaveParam param) {
        Map<String, Object> config = new LinkedHashMap<String, Object>();
        config.put("baseUrl", empty(param.getBaseUrl()).trim());
        String authHeader = trimOrNull(param.getAuthHeader());
        if (authHeader != null) {
            config.put("authHeader", authHeader);
        }
        String authValueTemplate = trimOrNull(param.getAuthValueTemplate());
        if (authValueTemplate != null) {
            config.put("authValueTemplate", authValueTemplate);
        }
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
     * 工具暴露名全局唯一：跨租户的全量 draft/published 配置 + 注册表现有工具（含平台自有）。
     * 注册表里绑定到本服务的工具视为自身占用跳过；副本保存可忽略源服务编码（ignoredCodes）。
     */
    private void checkToolNamesUnique(String tenant, String selfCode, Collection<String> tools,
                                      Set<String> ignoredCodes) {
        Set<String> names = new HashSet<String>(tools);
        names.remove("");
        if (names.isEmpty()) {
            return;
        }
        for (McpServiceEntity other : data.listAllAcrossTenants()) {
            if (tenant.equals(other.getTenantCode())
                    && (selfCode.equals(other.getCode()) || ignoredCodes.contains(other.getCode()))) {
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
        for (McpToolDto tool : registry.listTools()) {
            String existing = tool.getName();
            if (existing == null || !names.contains(existing)) {
                continue;
            }
            ServiceHubToolRegistrar.Binding binding = toolSource.resolve(existing);
            boolean self = binding != null && tenant.equals(binding.getTenant())
                    && selfCode.equals(binding.getServiceCode());
            if (!self) {
                throw ServiceHubStatusCode.TOOL_NAME_CONFLICT.fail(existing);
            }
        }
    }

    /** 副本工具名自动重命名：避开跨租户配置与注册表已占用的全部工具名，保证复制后可发布。 */
    private String renameClonedTools(String config) {
        Map<String, Object> root = parse(config);
        if (root == null) {
            return config;
        }
        List<Object> tools = elements(root.get("tools"));
        if (tools.isEmpty()) {
            return config;
        }
        Set<String> occupied = new HashSet<String>();
        for (McpServiceEntity other : data.listAllAcrossTenants()) {
            occupied.addAll(toolNames(other.getDraftConfig()));
            occupied.addAll(toolNames(other.getPublishedConfig()));
        }
        for (McpToolDto tool : registry.listTools()) {
            if (tool.getName() != null && StringUtils.hasText(tool.getName())) {
                occupied.add(tool.getName());
            }
        }
        List<Object> copiedTools = new ArrayList<Object>();
        for (Object item : tools) {
            if (!(item instanceof Map)) {
                copiedTools.add(item);
                continue;
            }
            Map<String, Object> copy = new LinkedHashMap<String, Object>(castMap(item));
            String oldName = textOr(copy.get("name"), "");
            if (StringUtils.hasText(oldName)) {
                String newName = uniqueCopiedToolName(oldName.trim(), occupied);
                occupied.add(newName);
                copy.put("name", newName);
            }
            copiedTools.add(copy);
        }
        Map<String, Object> copy = new LinkedHashMap<String, Object>(root);
        copy.put("tools", copiedTools);
        return Wire.write(copy);
    }

    private static String uniqueCopiedToolName(String name, Set<String> occupied) {
        String base = name.length() > 64 ? name.substring(0, 64) : name;
        String candidate = withToolSuffix(base, "_copy");
        if (!occupied.contains(candidate)) {
            return candidate;
        }
        for (int i = 2; i < 1000; i++) {
            candidate = withToolSuffix(base, "_copy" + i);
            if (!occupied.contains(candidate)) {
                return candidate;
            }
        }
        throw new ServiceHubException(ServiceHubStatusCode.CONFIG_INVALID.getCode(),
                "副本工具名无法生成唯一名称: " + name);
    }

    private static String withToolSuffix(String base, String suffix) {
        int maxBase = 64 - suffix.length();
        String head = base.length() > maxBase ? base.substring(0, maxBase) : base;
        return head + suffix;
    }

    private static boolean hasHeaderControlChar(String value) {
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            if (ch < 0x20 || ch == 0x7f) {
                return true;
            }
        }
        return false;
    }

    /** 工具名 -> 工具定义（保持原顺序）。 */
    private Map<String, Map<String, Object>> toolsByName(Map<String, Object> config) {
        Map<String, Map<String, Object>> tools =
                new LinkedHashMap<String, Map<String, Object>>();
        for (Object item : elements(config.get("tools"))) {
            if (!(item instanceof Map)) {
                continue;
            }
            Map<String, Object> tool = castMap(item);
            String name = text(tool.get("name"));
            if (StringUtils.hasText(name)) {
                tools.put(name, tool);
            }
        }
        return tools;
    }

    private List<String> toolNames(String config) {
        List<String> names = new ArrayList<String>();
        Map<String, Object> node = parse(config);
        if (node == null) {
            return names;
        }
        for (Object item : elements(node.get("tools"))) {
            String name = item instanceof Map ? text(castMap(item).get("name")) : null;
            if (StringUtils.hasText(name)) {
                names.add(name);
            }
        }
        return names;
    }

    private List<String> toolNamesFromConfig(Map<String, Object> config) {
        List<String> names = new ArrayList<String>();
        if (config == null) {
            return names;
        }
        for (Object item : elements(config.get("tools"))) {
            String name = item instanceof Map ? text(castMap(item).get("name")) : null;
            if (StringUtils.hasText(name)) {
                names.add(name);
            }
        }
        return names;
    }

    private int toolCount(String config) {
        Map<String, Object> node = parse(config);
        return node == null ? 0 : elements(node.get("tools")).size();
    }

    /** 版本流水落库：快照内容指纹 + 服务内递增序号，操作人取调用者；超留存量逻辑归档。 */
    private void recordVersion(ServiceHubCaller caller, String serviceCode, String snapshot,
                               String action, String remark) {
        String tenant = caller.getTenant();
        String operator = trimTo(caller.getActorName(), 100);
        McpServiceVersionEntity record = new McpServiceVersionEntity();
        record.setTenantCode(tenant);
        record.setServiceCode(serviceCode);
        record.setVersion(stamp(snapshot));
        record.setVersionNo(versionData.nextVersionNo(tenant, serviceCode));
        record.setAction(action);
        record.setRemark(trimTo(remark, 200));
        record.setConfigSnapshot(snapshot == null ? "{}" : snapshot);
        record.setToolCount(toolCount(snapshot));
        record.setOperatorId(caller.getActorId());
        record.setOperatorName(operator);
        record.setCreateBy(caller.getActorId());
        record.setUpdateBy(caller.getActorId());
        record.setCreateTime(LocalDateTime.now());
        record.setUpdateTime(LocalDateTime.now());
        versionData.insert(record);
        versionData.prune(tenant, serviceCode);
    }

    private ServiceVersionInfo versionInfo(McpServiceVersionEntity row, boolean current) {
        ServiceVersionInfo info = new ServiceVersionInfo();
        info.setId(row.getId());
        info.setVersion(row.getVersion());
        info.setVersionNo(row.getVersionNo());
        info.setAction(row.getAction());
        info.setRemark(row.getRemark());
        info.setToolCount(row.getToolCount() == null ? 0 : row.getToolCount());
        info.setOperator(row.getOperatorName());
        info.setPublishTime(row.getCreateTime());
        info.setCurrent(current);
        return info;
    }

    /** 快照指纹：FNV-1a 32bit（UTF-8 字节），8 位十六进制。 */
    private static String stamp(String text) {
        int hash = 0x811c9dc5;
        for (byte b : text.getBytes(StandardCharsets.UTF_8)) {
            hash ^= b & 0xff;
            hash *= 0x01000193;
        }
        return String.format("%08x", hash);
    }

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
        info.setOwnerId(row.getCreateBy());
        info.setOwnerName(row.getCreateName());
        info.setRevision(revisionOf(row));
        info.setUpdateTime(row.getUpdateTime());
        info.setPublishTime(row.getPublishTime());
        Map<String, Object> draft = parse(row.getDraftConfig());
        if (draft != null) {
            info.setBaseUrl(text(draft.get("baseUrl")));
            info.setToolCount(elements(draft.get("tools")).size());
            info.setAuthHeader(text(draft.get("authHeader")));
            info.setAuthValueTemplate(text(draft.get("authValueTemplate")));
            if (withConfig) {
                info.setDraftConfig(draft);
            }
        }
        Map<String, Object> published = parse(row.getPublishedConfig());
        if (published != null && withConfig) {
            info.setPublishedConfig(published);
        }
        // 草稿与线上快照不一致就提示，停用态同样提示（启用前可先发布新配置）
        info.setHasUnpublishedChanges(published != null && !published.equals(draft));
        return info;
    }

    private static int revisionOf(McpServiceEntity row) {
        return row.getRevision() == null ? 0 : row.getRevision();
    }

    /** 操作流水的配置快照：优先草稿，其次发布快照，都没有用空对象占位（列 NOT NULL）。 */
    private static String snapshotOf(McpServiceEntity row) {
        if (StringUtils.hasText(row.getDraftConfig())) {
            return row.getDraftConfig();
        }
        return StringUtils.hasText(row.getPublishedConfig()) ? row.getPublishedConfig() : "{}";
    }

    private static String trimTo(String value, int maxLen) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        return trimmed.length() <= maxLen ? trimmed : trimmed.substring(0, maxLen);
    }

    /** 解析配置 JSON 文本为普通 Map（Wire 读数）；空白/非法/非对象返回 null。 */
    private Map<String, Object> parse(String value) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        return Wire.toMap(Wire.read(value));
    }

    /** 发布/停用/启用/删除/回滚/恢复提交成功后再刷新注册表；无事务上下文时立即执行。 */
    private void refreshAfterCommit() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(
                    new TransactionSynchronization() {
                        @Override
                        public void afterCommit() {
                            toolSource.refresh();
                        }
                    });
        } else {
            toolSource.refresh();
        }
    }

    /** 调用人门禁：租户与主体 ID 必填（无登录权限体系时由 starter 头解析兜底）。 */
    private void requirePrincipal(ServiceHubCaller caller) {
        check(caller != null && StringUtils.hasText(caller.getTenant())
                && StringUtils.hasText(caller.getActorId()),
                ServiceHubStatusCode.IDENTITY_REQUIRED);
    }

    /**
     * 非租户全量权限时校验归属；口径与连接市场「我创建的服务」一致：
     * create_by 为本人，存量行缺 create_by 时按最后操作人认定。他人服务一律按不存在处理，不泄露存在性。
     */
    private void requireOwned(McpServiceEntity row, ServiceHubCaller caller) {
        if (caller.isTenantWide()) {
            return;
        }
        String me = caller.getActorId();
        boolean owned = me.equals(row.getCreateBy())
                || (row.getCreateBy() == null && me.equals(row.getUpdateBy()));
        if (!owned) {
            throw new ServiceHubException(ServiceHubStatusCode.NOT_FOUND);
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

    private static byte[] bytes(Object value) {
        return Wire.write(value).getBytes(StandardCharsets.UTF_8);
    }

    private static String join(List<String> parts) {
        StringBuilder out = new StringBuilder();
        for (String part : parts) {
            if (out.length() > 0) {
                out.append("；");
            }
            out.append(part);
        }
        return out.toString();
    }

    private static String textOr(Object value, String fallback) {
        return value instanceof String ? (String) value : fallback;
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

    private static String empty(String value) {
        return value == null ? "" : value;
    }

    private static String trimOrNull(String value) {
        return StringUtils.hasText(value) ? value.trim() : null;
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

    private static void check(boolean condition, ServiceHubStatusCode status, Object... params) {
        if (!condition) {
            throw params == null || params.length == 0
                    ? new ServiceHubException(status) : status.fail(params);
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> castMap(Object node) {
        return (Map<String, Object>) node;
    }
}
