package com.zifang.z.mcp.core.servicehub.service;

import com.zifang.z.mcp.core.json.Wire;
import com.zifang.z.mcp.core.registry.McpRegistry;
import com.zifang.z.mcp.core.servicehub.ServiceHubCaller;
import com.zifang.z.mcp.core.servicehub.ServiceHubException;
import com.zifang.z.mcp.core.servicehub.domain.McpServiceDataService;
import com.zifang.z.mcp.core.servicehub.domain.McpServiceEntity;
import com.zifang.z.mcp.core.servicehub.domain.McpServiceVersionDataService;
import com.zifang.z.mcp.core.servicehub.domain.McpServiceVersionEntity;
import com.zifang.z.mcp.core.servicehub.executor.McpUpstreamExecutor;
import com.zifang.z.mcp.core.servicehub.executor.UpstreamResult;
import com.zifang.z.mcp.core.servicehub.mcp.ServiceHubToolRegistrar;
import com.zifang.z.mcp.core.servicehub.security.McpUpstreamAuth;
import com.zifang.z.mcp.core.servicehub.security.ServiceHubCredentialCipher;
import com.zifang.z.mcp.core.servicehub.service.info.ServiceInfo;
import com.zifang.z.mcp.core.servicehub.service.info.ServiceVersionExport;
import com.zifang.z.mcp.core.servicehub.service.info.VersionDiffInfo;
import com.zifang.z.mcp.core.servicehub.service.param.ServiceSaveParam;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 服务定义域状态机：保存/发布/停用/启用/删除/回收站/复制/版本/回滚/对比/调试，
 * 数据层与鉴权 mock，注册表真实；语义对齐参考实现。
 */
class McpServiceHubServiceTest {

    private static final String CONFIG =
            "{\"baseUrl\":\"https://up.example.com\",\"tools\":[{\"name\":\"t1\","
                    + "\"description\":\"d\",\"schema\":{\"type\":\"object\"},"
                    + "\"method\":\"GET\",\"path\":\"/x\"}]}";

    private static final String TENANT = "t1";

    private McpServiceDataService data;
    private McpServiceVersionDataService versionData;
    private ServiceHubCredentialCipher cipher;
    private McpUpstreamAuth auth;
    private McpUpstreamExecutor executor;
    private McpRegistry registry;
    private ServiceHubToolRegistrar toolSource;
    private McpServiceHubService service;

    @BeforeEach
    void setUp() {
        data = mock(McpServiceDataService.class);
        versionData = mock(McpServiceVersionDataService.class);
        cipher = mock(ServiceHubCredentialCipher.class);
        auth = mock(McpUpstreamAuth.class);
        executor = mock(McpUpstreamExecutor.class);
        registry = new McpRegistry();
        toolSource = mock(ServiceHubToolRegistrar.class);
        when(data.save(any(McpServiceEntity.class), any())).thenReturn(true);
        when(versionData.nextVersionNo(anyString(), anyString())).thenReturn(1);
        service = new McpServiceHubService(registry, data, versionData, cipher, auth,
                toolSource, executor);
    }

    private ServiceHubCaller caller(boolean tenantWide) {
        return new ServiceHubCaller(TENANT, "1", "User", tenantWide);
    }

    private McpServiceEntity row(String status, String publishedConfig) {
        McpServiceEntity row = new McpServiceEntity();
        row.setId(1L);
        row.setTenantCode(TENANT);
        row.setCode("svc1");
        row.setName("svc1");
        row.setStatus(status);
        row.setRevision(0);
        row.setCreateBy("1");
        row.setDraftConfig(CONFIG);
        row.setPublishedConfig(publishedConfig);
        return row;
    }

    private ServiceSaveParam param() {
        ServiceSaveParam param = new ServiceSaveParam();
        param.setCode("svc1");
        param.setName("svc1");
        param.setDescription("d");
        param.setBaseUrl("https://up.example.com");
        Map<String, Object> schema = new LinkedHashMap<String, Object>();
        schema.put("type", "object");
        param.setTools(ServiceSaveParam.tools(
                ServiceSaveParam.tool("t1", "d", schema, "GET", "/x")));
        return param;
    }

    // ---------------------------------------------------------------- save

    @Test
    void createSaveStampsCreatorAndRecordsVersion() {
        when(data.byCode(TENANT, "svc1", true)).thenReturn(null);
        when(data.codeOccupied(TENANT, "svc1")).thenReturn(false);
        when(data.listAllAcrossTenants()).thenReturn(Collections.<McpServiceEntity>emptyList());
        ServiceInfo info = service.save(param(), true, null, caller(true));
        assertEquals(McpServiceEntity.STATUS_DRAFT, info.getStatus());
        assertEquals(0, info.getRevision());
        ArgumentCaptor<McpServiceEntity> captor = ArgumentCaptor.forClass(McpServiceEntity.class);
        verify(data).save(captor.capture(), isNull());
        McpServiceEntity saved = captor.getValue();
        assertEquals("1", saved.getCreateBy());
        assertEquals("User", saved.getCreateName());
        verify(versionData).insert(any(McpServiceVersionEntity.class));
        verify(versionData).prune(TENANT, "svc1");
    }

    @Test
    void createSaveEncryptsCookie() {
        when(data.byCode(TENANT, "svc1", true)).thenReturn(null);
        when(data.listAllAcrossTenants()).thenReturn(Collections.<McpServiceEntity>emptyList());
        ServiceSaveParam withCookie = param();
        withCookie.setAuthType("cookie");
        withCookie.setCookie("SESSION=abc");
        service.save(withCookie, true, null, caller(true));
        verify(cipher).encrypt(any(McpServiceEntity.class),
                eq("{\"type\":\"cookie\",\"cookie\":\"SESSION=abc\"}"));
    }

    @Test
    void createSaveRejectsOccupiedCode() {
        when(data.byCode(TENANT, "svc1", true)).thenReturn(null);
        when(data.codeOccupied(TENANT, "svc1")).thenReturn(true);
        ServiceHubException e = assertThrows(ServiceHubException.class,
                () -> service.save(param(), true, null, caller(true)));
        assertEquals(54003, e.getCode());
    }

    @Test
    void updateSaveRejectsRevisionConflict() {
        McpServiceEntity row = row(McpServiceEntity.STATUS_DRAFT, null);
        row.setRevision(3);
        when(data.byCode(TENANT, "svc1", true)).thenReturn(row);
        ServiceHubException e = assertThrows(ServiceHubException.class,
                () -> service.save(param(), false, 2L, caller(true)));
        assertEquals(54014, e.getCode());
    }

    @Test
    void updateSaveConflictFromConditionalUpdate() {
        McpServiceEntity row = row(McpServiceEntity.STATUS_DRAFT, null);
        when(data.byCode(TENANT, "svc1", true)).thenReturn(row);
        when(data.listAllAcrossTenants()).thenReturn(Collections.<McpServiceEntity>emptyList());
        when(data.save(any(McpServiceEntity.class), any())).thenReturn(false);
        ServiceHubException e = assertThrows(ServiceHubException.class,
                () -> service.save(param(), false, null, caller(true)));
        assertEquals(54014, e.getCode());
    }

    @Test
    void updateSaveRejectsOwnedByOthers() {
        McpServiceEntity row = row(McpServiceEntity.STATUS_DRAFT, null);
        row.setCreateBy("2");
        when(data.byCode(TENANT, "svc1", true)).thenReturn(row);
        ServiceHubException e = assertThrows(ServiceHubException.class,
                () -> service.save(param(), false, null, caller(false)));
        assertEquals(54002, e.getCode());
    }

    @Test
    void saveRejectsToolNameTakenByOtherTenantService() {
        when(data.byCode(TENANT, "svc1", true)).thenReturn(null);
        McpServiceEntity other = row(McpServiceEntity.STATUS_DRAFT, null);
        other.setTenantCode("t2");
        other.setCode("svc2");
        when(data.listAllAcrossTenants()).thenReturn(Collections.singletonList(other));
        ServiceHubException e = assertThrows(ServiceHubException.class,
                () -> service.save(param(), true, null, caller(true)));
        assertEquals(54004, e.getCode());
        assertTrue(e.getMessage().contains("t1"));
    }

    @Test
    void saveSkipsOwnRegisteredToolButRejectsOthers() {
        when(data.byCode(TENANT, "svc1", true)).thenReturn(
                row(McpServiceEntity.STATUS_PUBLISHED, CONFIG));
        when(data.listAllAcrossTenants()).thenReturn(Collections.<McpServiceEntity>emptyList());
        registry.tool("t1").description("self").inputSchema("{}").register(args -> "x");
        when(toolSource.resolve("t1")).thenReturn(
                new ServiceHubToolRegistrar.Binding(TENANT, "svc1"));
        assertEquals("svc1", service.save(param(), false, null, caller(true)).getCode());

        when(toolSource.resolve("t1")).thenReturn(
                new ServiceHubToolRegistrar.Binding(TENANT, "other"));
        ServiceHubException e = assertThrows(ServiceHubException.class,
                () -> service.save(param(), false, null, caller(true)));
        assertEquals(54004, e.getCode());
    }

    @Test
    void pageScopesToOwnerWithoutTenantWidePermission() {
        when(data.page(eq(TENANT), isNull(), isNull(), eq("1"), eq(1L), eq(20L)))
                .thenReturn(new Page<McpServiceEntity>(1, 20));
        ServicePageView.assertTotal(service.page(1, 20, null, null, caller(false)), 0);
        verify(data).page(eq(TENANT), isNull(), isNull(), eq("1"), eq(1L), eq(20L));
    }

    @Test
    void pageKeepsTenantScopeForTenantWidePermission() {
        when(data.page(eq(TENANT), isNull(), isNull(), isNull(), eq(1L), eq(20L)))
                .thenReturn(new Page<McpServiceEntity>(1, 20));
        ServicePageView.assertTotal(service.page(1, 20, null, null, caller(true)), 0);
    }

    @Test
    void pageGuardsBounds() {
        assertEquals(54001, assertThrows(ServiceHubException.class,
                () -> service.page(0, 20, null, null, caller(true))).getCode());
        assertEquals(54001, assertThrows(ServiceHubException.class,
                () -> service.page(1, 101, null, null, caller(true))).getCode());
    }

    // -------------------------------------------------------------- detail/info

    @Test
    void publishedRowWithoutDraftChangeHasNoUnpublishedChanges() {
        when(data.byCode(TENANT, "svc1", false))
                .thenReturn(row(McpServiceEntity.STATUS_PUBLISHED, CONFIG));
        ServiceInfo info = service.detail("svc1", caller(true));
        assertFalse(info.isHasUnpublishedChanges());
        assertNotNull(info.getDraftConfig());
        assertNotNull(info.getPublishedConfig());
        assertEquals("https://up.example.com", info.getBaseUrl());
        assertEquals(1, info.getToolCount());
        assertEquals("1", info.getOwnerId());
        assertFalse(info.isCredentialConfigured());
    }

    @Test
    void savingDraftOnPublishedServiceFlipsHasUnpublishedChanges() {
        McpServiceEntity row = row(McpServiceEntity.STATUS_PUBLISHED, CONFIG);
        when(data.byCode(TENANT, "svc1", true)).thenReturn(row);
        when(data.listAllAcrossTenants()).thenReturn(Collections.<McpServiceEntity>emptyList());
        ServiceSaveParam changed = param();
        changed.getTools().get(0).setPath("/y");
        assertTrue(service.save(changed, false, null, caller(true)).isHasUnpublishedChanges());
    }

    @Test
    void detailRejectsServiceOwnedByOthers() {
        McpServiceEntity row = row(McpServiceEntity.STATUS_PUBLISHED, CONFIG);
        row.setCreateBy("2");
        when(data.byCode(TENANT, "svc1", false)).thenReturn(row);
        assertEquals(54002, assertThrows(ServiceHubException.class,
                () -> service.detail("svc1", caller(false))).getCode());
        assertEquals("svc1", service.detail("svc1", caller(true)).getCode());
    }

    @Test
    void detailAcceptsLegacyRowOwnedByLastOperator() {
        McpServiceEntity row = row(McpServiceEntity.STATUS_DRAFT, null);
        row.setCreateBy(null);
        row.setUpdateBy("1");
        when(data.byCode(TENANT, "svc1", false)).thenReturn(row);
        assertEquals("svc1", service.detail("svc1", caller(false)).getCode());
    }

    // ---------------------------------------------------------------- publish

    @Test
    void publishSnapshotsDraftRecordsVersionAndRefreshes() {
        McpServiceEntity row = row(McpServiceEntity.STATUS_DRAFT, null);
        when(data.byCode(TENANT, "svc1", true)).thenReturn(row);
        when(data.listAllAcrossTenants()).thenReturn(Collections.<McpServiceEntity>emptyList());
        ServiceInfo info = service.publish("svc1", "首发", caller(true));
        assertEquals(McpServiceEntity.STATUS_PUBLISHED, info.getStatus());
        assertNotNull(info.getPublishTime());
        verify(data).changeStatus(eq(TENANT), eq("svc1"),
                eq(McpServiceEntity.STATUS_PUBLISHED), eq(CONFIG),
                any(LocalDateTime.class), eq("1"));
        ArgumentCaptor<McpServiceVersionEntity> version =
                ArgumentCaptor.forClass(McpServiceVersionEntity.class);
        verify(versionData).insert(version.capture());
        assertEquals(McpServiceVersionEntity.ACTION_PUBLISH, version.getValue().getAction());
        assertEquals("首发", version.getValue().getRemark());
        assertEquals("User", version.getValue().getOperatorName());
        verify(toolSource).refresh();
    }

    @Test
    void publishDisabledServiceKeepsDisabled() {
        McpServiceEntity row = row(McpServiceEntity.STATUS_DISABLED, CONFIG);
        when(data.byCode(TENANT, "svc1", true)).thenReturn(row);
        when(data.listAllAcrossTenants()).thenReturn(Collections.<McpServiceEntity>emptyList());
        ServiceInfo info = service.publish("svc1", null, caller(true));
        assertEquals(McpServiceEntity.STATUS_DISABLED, info.getStatus());
    }

    @Test
    void publishRejectsInvalidDraftConfig() {
        McpServiceEntity row = row(McpServiceEntity.STATUS_DRAFT, null);
        row.setDraftConfig("{\"tools\":\"not-a-list\"}");
        when(data.byCode(TENANT, "svc1", true)).thenReturn(row);
        assertEquals(54005, assertThrows(ServiceHubException.class,
                () -> service.publish("svc1", null, caller(true))).getCode());
    }

    @Test
    void publishRejectsAuthTypeWithoutCredential() {
        McpServiceEntity row = row(McpServiceEntity.STATUS_DRAFT, null);
        row.setAuthType("cookie");
        when(data.byCode(TENANT, "svc1", true)).thenReturn(row);
        assertEquals(54009, assertThrows(ServiceHubException.class,
                () -> service.publish("svc1", null, caller(true))).getCode());
    }

    // ------------------------------------------------------- disable / enable / delete

    @Test
    void disableRecordsActionAndRefreshes() {
        McpServiceEntity row = row(McpServiceEntity.STATUS_PUBLISHED, CONFIG);
        when(data.byCode(TENANT, "svc1", true)).thenReturn(row);
        service.disable("svc1", caller(true));
        verify(data).changeStatus(eq(TENANT), eq("svc1"),
                eq(McpServiceEntity.STATUS_DISABLED), isNull(), isNull(), eq("1"));
        ArgumentCaptor<McpServiceVersionEntity> version =
                ArgumentCaptor.forClass(McpServiceVersionEntity.class);
        verify(versionData).insert(version.capture());
        assertEquals(McpServiceVersionEntity.ACTION_DISABLE, version.getValue().getAction());
        verify(toolSource).refresh();
    }

    @Test
    void disableRejectsAlreadyDisabled() {
        when(data.byCode(TENANT, "svc1", true))
                .thenReturn(row(McpServiceEntity.STATUS_DISABLED, CONFIG));
        assertEquals(54001, assertThrows(ServiceHubException.class,
                () -> service.disable("svc1", caller(true))).getCode());
    }

    @Test
    void enableRejectsNonDisabledAndEmptySnapshot() {
        when(data.byCode(TENANT, "svc1", true))
                .thenReturn(row(McpServiceEntity.STATUS_PUBLISHED, CONFIG));
        assertEquals(54001, assertThrows(ServiceHubException.class,
                () -> service.enable("svc1", caller(true))).getCode());
        McpServiceEntity disabled = row(McpServiceEntity.STATUS_DISABLED, null);
        when(data.byCode(TENANT, "svc1", true)).thenReturn(disabled);
        assertEquals(54008, assertThrows(ServiceHubException.class,
                () -> service.enable("svc1", caller(true))).getCode());
    }

    @Test
    void enableChecksToolNamesAndRecordsAction() {
        McpServiceEntity row = row(McpServiceEntity.STATUS_DISABLED, CONFIG);
        when(data.byCode(TENANT, "svc1", true)).thenReturn(row);
        when(data.listAllAcrossTenants()).thenReturn(Collections.<McpServiceEntity>emptyList());
        service.enable("svc1", caller(true));
        verify(data).changeStatus(eq(TENANT), eq("svc1"),
                eq(McpServiceEntity.STATUS_PUBLISHED), isNull(), isNull(), eq("1"));
        ArgumentCaptor<McpServiceVersionEntity> version =
                ArgumentCaptor.forClass(McpServiceVersionEntity.class);
        verify(versionData).insert(version.capture());
        assertEquals(McpServiceVersionEntity.ACTION_ENABLE, version.getValue().getAction());
    }

    @Test
    void deleteSoftDeletesAndRecordsAction() {
        McpServiceEntity row = row(McpServiceEntity.STATUS_PUBLISHED, CONFIG);
        when(data.byCode(TENANT, "svc1", true)).thenReturn(row);
        service.delete("svc1", caller(true));
        verify(data).softDelete(TENANT, "svc1", "1");
        ArgumentCaptor<McpServiceVersionEntity> version =
                ArgumentCaptor.forClass(McpServiceVersionEntity.class);
        verify(versionData).insert(version.capture());
        assertEquals(McpServiceVersionEntity.ACTION_DELETE, version.getValue().getAction());
        verify(toolSource).refresh();
    }

    @Test
    void recycleBinScopesOwner() {
        McpServiceEntity deleted = row(McpServiceEntity.STATUS_DRAFT, null);
        deleted.setIsDeleted(1);
        when(data.listDeleted(TENANT, "1")).thenReturn(Collections.singletonList(deleted));
        assertEquals(1, service.recycleBin(caller(false)).size());
        verify(data).listDeleted(TENANT, "1");
    }

    @Test
    void restoreRechecksToolNamesAndRefreshes() {
        McpServiceEntity deleted = row(McpServiceEntity.STATUS_DRAFT, null);
        deleted.setIsDeleted(1);
        when(data.findDeletedByCode(TENANT, "svc1", true)).thenReturn(deleted);
        when(data.listAllAcrossTenants()).thenReturn(Collections.<McpServiceEntity>emptyList());
        when(data.restore(TENANT, "svc1", "1")).thenReturn(true);
        ServiceInfo info = service.restore("svc1", caller(true));
        assertEquals("svc1", info.getCode());
        ArgumentCaptor<McpServiceVersionEntity> version =
                ArgumentCaptor.forClass(McpServiceVersionEntity.class);
        verify(versionData).insert(version.capture());
        assertEquals(McpServiceVersionEntity.ACTION_RESTORE, version.getValue().getAction());
        verify(toolSource).refresh();
    }

    // ---------------------------------------------------------------- clone

    @Test
    void cloneRenamesToolsAndReencryptsCredential() {
        McpServiceEntity source = row(McpServiceEntity.STATUS_PUBLISHED, CONFIG);
        source.setCookieCipher("cipher");
        when(data.byCode(TENANT, "svc1", false)).thenReturn(source);
        when(data.codeExists(TENANT, "svc2")).thenReturn(false);
        when(data.codeOccupied(TENANT, "svc2")).thenReturn(false);
        when(data.listAllAcrossTenants()).thenReturn(Collections.singletonList(source));
        when(cipher.decrypt(source)).thenReturn("plain-envelope");
        ServiceInfo info = service.clone("svc1", "svc2", null, caller(true));
        assertEquals("svc2", info.getCode());
        assertEquals("svc1-副本", info.getName());
        ArgumentCaptor<McpServiceEntity> captor = ArgumentCaptor.forClass(McpServiceEntity.class);
        verify(data).save(captor.capture(), isNull());
        Map<String, Object> config = Wire.toMap(Wire.read(captor.getValue().getDraftConfig()));
        Map<?, ?> tool = (Map<?, ?>) ((List<?>) config.get("tools")).get(0);
        assertEquals("t1_copy", tool.get("name"));
        verify(cipher).encrypt(any(McpServiceEntity.class), eq("plain-envelope"));
        ArgumentCaptor<McpServiceVersionEntity> version =
                ArgumentCaptor.forClass(McpServiceVersionEntity.class);
        verify(versionData).insert(version.capture());
        assertEquals(McpServiceVersionEntity.ACTION_CLONE, version.getValue().getAction());
        assertEquals("复制自 svc1", version.getValue().getRemark());
    }

    @Test
    void cloneRejectsExistingCode() {
        when(data.byCode(TENANT, "svc1", false)).thenReturn(row(McpServiceEntity.STATUS_DRAFT, null));
        when(data.codeExists(TENANT, "svc2")).thenReturn(true);
        assertEquals(54003, assertThrows(ServiceHubException.class,
                () -> service.clone("svc1", "svc2", "x", caller(true))).getCode());
    }

    // ---------------------------------------------------------------- versions

    @Test
    void versionsMarksLatestRollbackableAsCurrent() {
        McpServiceVersionEntity publish = version(10L, 2, McpServiceVersionEntity.ACTION_PUBLISH);
        McpServiceVersionEntity save = version(11L, 3, McpServiceVersionEntity.ACTION_SAVE);
        McpServiceVersionEntity older = version(9L, 1, McpServiceVersionEntity.ACTION_PUBLISH);
        when(data.byCode(TENANT, "svc1", false)).thenReturn(row(McpServiceEntity.STATUS_PUBLISHED, CONFIG));
        when(versionData.list(TENANT, "svc1")).thenReturn(Arrays.asList(save, publish, older));
        List<com.zifang.z.mcp.core.servicehub.service.info.ServiceVersionInfo> list =
                service.versions("svc1", caller(true));
        assertFalse(list.get(0).isCurrent());
        assertTrue(list.get(1).isCurrent());
        assertFalse(list.get(1).isRollbackable());
        assertTrue(list.get(2).isRollbackable());
    }

    @Test
    void versionsBackfillsLegacyPublishedService() {
        McpServiceEntity row = row(McpServiceEntity.STATUS_PUBLISHED, CONFIG);
        row.setPublishTime(LocalDateTime.now());
        row.setCreateName("Legacy");
        when(data.byCode(TENANT, "svc1", false)).thenReturn(row);
        when(versionData.list(TENANT, "svc1"))
                .thenReturn(Collections.<McpServiceVersionEntity>emptyList())
                .thenReturn(Collections.<McpServiceVersionEntity>emptyList())
                .thenReturn(Collections.singletonList(
                        version(1L, 1, McpServiceVersionEntity.ACTION_PUBLISH)));
        when(data.byCode(TENANT, "svc1", true)).thenReturn(row);
        assertEquals(1, service.versions("svc1", caller(true)).size());
        ArgumentCaptor<McpServiceVersionEntity> captor =
                ArgumentCaptor.forClass(McpServiceVersionEntity.class);
        verify(versionData).insert(captor.capture());
        assertEquals(McpServiceVersionEntity.ACTION_PUBLISH, captor.getValue().getAction());
        assertEquals("存量发布快照回填", captor.getValue().getRemark());
    }

    @Test
    void exportVersionsIncludesArchivedAndConfigSnapshot() {
        McpServiceVersionEntity active = version(10L, 2, McpServiceVersionEntity.ACTION_PUBLISH);
        McpServiceVersionEntity archived = version(9L, 1, McpServiceVersionEntity.ACTION_PUBLISH);
        archived.setIsDeleted(1);
        when(data.byCode(TENANT, "svc1", false)).thenReturn(row(McpServiceEntity.STATUS_PUBLISHED, CONFIG));
        when(versionData.list(TENANT, "svc1")).thenReturn(Collections.singletonList(active));
        when(versionData.listArchived(TENANT, "svc1")).thenReturn(Collections.singletonList(archived));
        when(versionData.retentionLimit()).thenReturn(100);
        ServiceVersionExport export = service.exportVersions("svc1", caller(true));
        assertEquals(1, export.getActiveCount());
        assertEquals(1, export.getArchivedCount());
        assertEquals(2, export.getVersions().size());
        assertTrue(export.getVersions().get(0).isCurrent());
        assertTrue(export.getVersions().get(1).isArchived());
        assertNotNull(export.getVersions().get(1).getConfigSnapshot());
    }

    @Test
    void rollbackResetsSnapshotAndRecordsVersion() {
        McpServiceVersionEntity current = version(10L, 2, McpServiceVersionEntity.ACTION_PUBLISH);
        McpServiceVersionEntity target = version(9L, 1, McpServiceVersionEntity.ACTION_PUBLISH);
        when(data.byCode(TENANT, "svc1", true)).thenReturn(row(McpServiceEntity.STATUS_PUBLISHED, CONFIG));
        when(versionData.byId(TENANT, "svc1", 9L)).thenReturn(target);
        when(versionData.list(TENANT, "svc1")).thenReturn(Arrays.asList(current, target));
        service.rollback("svc1", 9L, "回退", caller(true));
        verify(data).resetToSnapshot(eq(TENANT), eq("svc1"), eq(CONFIG),
                any(LocalDateTime.class), eq("1"));
        ArgumentCaptor<McpServiceVersionEntity> version =
                ArgumentCaptor.forClass(McpServiceVersionEntity.class);
        verify(versionData).insert(version.capture());
        assertEquals(McpServiceVersionEntity.ACTION_ROLLBACK, version.getValue().getAction());
    }

    @Test
    void rollbackRejectsCurrentAndNonPublishVersion() {
        McpServiceVersionEntity current = version(10L, 2, McpServiceVersionEntity.ACTION_PUBLISH);
        when(data.byCode(TENANT, "svc1", true)).thenReturn(row(McpServiceEntity.STATUS_PUBLISHED, CONFIG));
        when(versionData.byId(TENANT, "svc1", 10L)).thenReturn(current);
        when(versionData.list(TENANT, "svc1")).thenReturn(Collections.singletonList(current));
        assertEquals(54013, assertThrows(ServiceHubException.class,
                () -> service.rollback("svc1", 10L, null, caller(true))).getCode());

        McpServiceVersionEntity save = version(11L, 3, McpServiceVersionEntity.ACTION_SAVE);
        when(versionData.byId(TENANT, "svc1", 11L)).thenReturn(save);
        assertEquals(54015, assertThrows(ServiceHubException.class,
                () -> service.rollback("svc1", 11L, null, caller(true))).getCode());
    }

    @Test
    void versionDiffComparesToolsByName() {
        String oldConfig = "{\"baseUrl\":\"https://a.example.com\",\"tools\":["
                + "{\"name\":\"same\",\"method\":\"GET\",\"path\":\"/x\"},"
                + "{\"name\":\"removed\",\"method\":\"GET\",\"path\":\"/r\"}]}";
        String newConfig = "{\"baseUrl\":\"https://b.example.com\",\"tools\":["
                + "{\"name\":\"same\",\"method\":\"GET\",\"path\":\"/x\"},"
                + "{\"name\":\"added\",\"method\":\"GET\",\"path\":\"/a\"},"
                + "{\"name\":\"changed\",\"method\":\"POST\",\"path\":\"/c\"}]}";
        McpServiceVersionEntity target = version(9L, 1, McpServiceVersionEntity.ACTION_PUBLISH);
        target.setConfigSnapshot(oldConfig);
        McpServiceEntity row = row(McpServiceEntity.STATUS_PUBLISHED, newConfig);
        row.setDraftConfig(newConfig);
        when(data.byCode(TENANT, "svc1", false)).thenReturn(row);
        when(versionData.byId(TENANT, "svc1", 9L)).thenReturn(target);
        VersionDiffInfo diff = service.versionDiff("svc1", 9L, caller(true));
        assertEquals("https://a.example.com", diff.getBaseUrlBefore());
        assertEquals("https://b.example.com", diff.getBaseUrlAfter());
        assertEquals(2, diff.getToolCountBefore());
        assertEquals(3, diff.getToolCountAfter());
        assertEquals("SAME", diff.getTools().get(0).getChange());
        assertEquals("REMOVED", diff.getTools().get(1).getChange());
        assertEquals("ADDED", diff.getTools().get(2).getChange());
    }

    // ---------------------------------------------------------------- debug

    @Test
    void debugUsesDraftByDefaultAndPublishedWhenRequested() throws IOException {
        McpServiceEntity row = row(McpServiceEntity.STATUS_PUBLISHED, CONFIG);
        when(data.byCode(TENANT, "svc1", false)).thenReturn(row);
        when(auth.resolve(row)).thenReturn(McpUpstreamAuth.noneAuth());
        when(auth.exchange(any(McpUpstreamExecutor.class), any(), any(), any(),
                anyString(), anyString(), any(), anyBoolean()))
                .thenReturn(new UpstreamResult(404, "nope", false));
        assertEquals(404, service.debug("svc1", "t1",
                new LinkedHashMap<String, Object>(), false, caller(true)).getStatus());
        assertEquals(404, service.debug("svc1", "t1",
                new LinkedHashMap<String, Object>(), true, caller(true)).getStatus());
    }

    @Test
    void debugReportsMissingToolAndNetworkErrors() throws IOException {
        McpServiceEntity row = row(McpServiceEntity.STATUS_PUBLISHED, CONFIG);
        when(data.byCode(TENANT, "svc1", false)).thenReturn(row);
        when(auth.resolve(row)).thenReturn(McpUpstreamAuth.noneAuth());
        assertEquals(0, service.debug("svc1", "ghost",
                new LinkedHashMap<String, Object>(), false, caller(true)).getStatus());
        when(auth.exchange(any(McpUpstreamExecutor.class), any(), any(), any(),
                anyString(), anyString(), any(), anyBoolean())).thenThrow(new IOException("boom"));
        assertEquals(0, service.debug("svc1", "t1",
                new LinkedHashMap<String, Object>(), false, caller(true)).getStatus());
    }

    @Test
    void debugRejectsArgumentsFailingSchema() throws IOException {
        McpServiceEntity row = row(McpServiceEntity.STATUS_PUBLISHED, CONFIG);
        when(data.byCode(TENANT, "svc1", false)).thenReturn(row);
        when(auth.resolve(row)).thenReturn(McpUpstreamAuth.noneAuth());
        Map<String, Object> args = new LinkedHashMap<String, Object>();
        args.put("extra", "x");
        // CONFIG schema 未声明 additionalProperties=false，允许额外字段；换成约束 schema 校验失败
        row.setDraftConfig("{\"baseUrl\":\"https://up.example.com\",\"tools\":[{\"name\":\"t1\","
                + "\"description\":\"d\",\"schema\":{\"type\":\"object\",\"required\":[\"id\"]},"
                + "\"method\":\"GET\",\"path\":\"/x\"}]}");
        com.zifang.z.mcp.core.servicehub.service.info.DebugInfo info =
                service.debug("svc1", "t1", args, false, caller(true));
        assertEquals(0, info.getStatus());
        assertTrue(info.getMessage().contains("参数校验未通过"));
    }

    @Test
    void debugDraftValidatesBaseUrlAndUsesDraftAuth() throws IOException {
        when(auth.resolveDraft(any(ServiceSaveParam.class)))
                .thenReturn(McpUpstreamAuth.noneAuth());
        when(auth.exchange(any(McpUpstreamExecutor.class), any(), any(), any(),
                eq(TENANT), eq("draft"), any(), anyBoolean()))
                .thenReturn(new UpstreamResult(200, "{}", false));
        ServiceSaveParam param = param();
        assertEquals(200, service.debugDraft(param, "t1",
                new LinkedHashMap<String, Object>(), caller(true)).getStatus());
        ServiceSaveParam bad = param();
        bad.setBaseUrl(null);
        assertEquals(54001, assertThrows(ServiceHubException.class,
                () -> service.debugDraft(bad, "t1", new LinkedHashMap<String, Object>(),
                        caller(true))).getCode());
    }

    // ---------------------------------------------------------------- connect test

    @Test
    void connectTestHandshakesAndCountsTools() throws IOException {
        McpUpstreamExecutor real = mock(McpUpstreamExecutor.class);
        when(real.postJson(anyString(), any(), any()))
                .thenReturn(new UpstreamResult(200,
                        "{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{\"protocolVersion\":\"2025-06-18\","
                                + "\"serverInfo\":{\"name\":\"demo\",\"version\":\"1\"}}}", false))
                .thenReturn(new UpstreamResult(202, "", false))
                .thenReturn(new UpstreamResult(200,
                        "{\"jsonrpc\":\"2.0\",\"id\":2,\"result\":{\"tools\":[{\"name\":\"a\"},{\"name\":\"b\"}]}}",
                        false));
        org.springframework.test.util.ReflectionTestUtils.setField(service, "executor", real);
        com.zifang.z.mcp.core.servicehub.service.info.ConnectInfo info =
                service.connectTest("https://mcp.example.com/api", null, caller(true));
        assertTrue(info.isOk());
        assertEquals("demo", info.getServerName());
        assertEquals(2, info.getToolCount());
    }

    @Test
    void connectTestRejectsBadHeadersAndReportsHandshakeProblems() throws IOException {
        Map<String, String> bad = new LinkedHashMap<String, String>();
        bad.put("Host", "evil");
        assertEquals(54005, assertThrows(ServiceHubException.class,
                () -> service.connectTest("https://mcp.example.com", bad, caller(true))).getCode());
        McpUpstreamExecutor real = mock(McpUpstreamExecutor.class);
        when(real.postJson(anyString(), any(), any()))
                .thenReturn(new UpstreamResult(401, "", false));
        org.springframework.test.util.ReflectionTestUtils.setField(service, "executor", real);
        com.zifang.z.mcp.core.servicehub.service.info.ConnectInfo info =
                service.connectTest("https://mcp.example.com", null, caller(true));
        assertFalse(info.isOk());
        assertEquals(401, info.getStatus());
        assertTrue(info.getMessage().contains("initialize"));
    }

    private static McpServiceVersionEntity version(Long id, Integer no, String action) {
        McpServiceVersionEntity row = new McpServiceVersionEntity();
        row.setId(id);
        row.setTenantCode(TENANT);
        row.setServiceCode("svc1");
        row.setVersionNo(no);
        row.setVersion("v" + no);
        row.setAction(action);
        row.setConfigSnapshot(CONFIG);
        row.setToolCount(1);
        row.setOperatorName("User");
        row.setCreateTime(LocalDateTime.now());
        return row;
    }

    /** 小助手：避免未使用的 import 告警. */
    private static final class ServicePageView {
        static void assertTotal(com.zifang.z.mcp.core.servicehub.service.info.ServicePage page,
                                long expected) {
            assertEquals(expected, page.getTotal());
        }
    }
}
