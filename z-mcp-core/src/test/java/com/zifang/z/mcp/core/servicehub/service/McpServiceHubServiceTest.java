package com.zifang.z.mcp.core.servicehub.service;

import com.zifang.z.mcp.core.json.Wire;
import com.zifang.z.mcp.core.registry.McpRegistry;
import com.zifang.z.mcp.core.servicehub.ServiceHubException;
import com.zifang.z.mcp.core.servicehub.ServiceHubProperties;
import com.zifang.z.mcp.core.servicehub.domain.McpServiceDataService;
import com.zifang.z.mcp.core.servicehub.domain.McpServiceEntity;
import com.zifang.z.mcp.core.servicehub.executor.McpUpstreamExecutor;
import com.zifang.z.mcp.core.servicehub.executor.UpstreamResult;
import com.zifang.z.mcp.core.servicehub.mcp.ServiceHubToolRegistrar;
import com.zifang.z.mcp.core.servicehub.security.McpUpstreamAuth;
import com.zifang.z.mcp.core.servicehub.security.ServiceHubCredentialCipher;
import com.zifang.z.mcp.core.servicehub.service.info.DebugInfo;
import com.zifang.z.mcp.core.servicehub.service.info.ServiceInfo;
import com.zifang.z.mcp.core.servicehub.service.param.ServiceSaveParam;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.io.IOException;
import java.util.ArrayList;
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
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 保存/发布/停用/启用/调试状态机：mapper（McpServiceDataService）用 Mockito mock，
 * 注册表与工具挂载走真实 McpRegistry + ServiceHubToolRegistrar，凭据与上游执行 mock。
 * 状态机语义与 future-brain McpHubService 对齐。
 */
class McpServiceHubServiceTest {

    /** 新扁平形态配置：{baseUrl, tools:[{...,method,path,...}]} */
    private static final String CONFIG =
            "{\"baseUrl\":\"http://127.0.0.1:1\",\"tools\":[{\"name\":\"t1\","
                    + "\"description\":\"d\",\"schema\":{\"type\":\"object\"},"
                    + "\"method\":\"GET\",\"path\":\"/x\"}]}";

    private static final String TENANT = "default";
    private static final String ACTOR = "tester";

    private McpServiceDataService data;
    private ServiceHubCredentialCipher cipher;
    private McpUpstreamAuth auth;
    private McpUpstreamExecutor executor;
    private McpRegistry registry;
    private ServiceHubToolRegistrar registrar;
    private McpServiceHubService service;

    @BeforeEach
    void setUp() {
        data = mock(McpServiceDataService.class);
        cipher = mock(ServiceHubCredentialCipher.class);
        auth = mock(McpUpstreamAuth.class);
        executor = mock(McpUpstreamExecutor.class);
        registry = new McpRegistry();
        registrar = new ServiceHubToolRegistrar(registry, data,
                new McpUpstreamExecutor(new ServiceHubProperties()), auth,
                new ServiceHubProperties());
        service = new McpServiceHubService(registry, data, cipher, auth, registrar, executor);
    }

    private McpServiceEntity row(String status, String publishedConfig) {
        McpServiceEntity row = new McpServiceEntity();
        row.setId(1L);
        row.setTenantCode(TENANT);
        row.setCode("svc1");
        row.setName("svc1");
        row.setStatus(status);
        row.setDraftConfig(CONFIG);
        row.setPublishedConfig(publishedConfig);
        return row;
    }

    private ServiceSaveParam param() {
        ServiceSaveParam param = new ServiceSaveParam();
        param.setCode("svc1");
        param.setName("svc1");
        param.setDescription("d");
        param.setBaseUrl("http://127.0.0.1:1");
        Map<String, Object> schema = new LinkedHashMap<String, Object>();
        schema.put("type", "object");
        param.setTools(ServiceSaveParam.tools(
                ServiceSaveParam.tool("t1", "d", schema, "GET", "/x")));
        return param;
    }

    // ---------------------------------------------------------------- save

    @Test
    void saveCreateWritesDraftWithFlatConfig() {
        when(data.byCode(TENANT, "svc1", true)).thenReturn(null);
        ServiceInfo info = service.save(param(), true, TENANT, ACTOR);

        assertEquals(McpServiceEntity.STATUS_DRAFT, info.getStatus());
        ArgumentCaptor<McpServiceEntity> captor = ArgumentCaptor.forClass(McpServiceEntity.class);
        verify(data).save(captor.capture());
        McpServiceEntity saved = captor.getValue();
        assertEquals(McpServiceEntity.STATUS_DRAFT, saved.getStatus());
        assertEquals(ACTOR, saved.getCreateBy());
        assertNotNull(saved.getCreateTime());
        Map<String, Object> config = Wire.toMap(Wire.read(saved.getDraftConfig()));
        assertEquals("http://127.0.0.1:1", config.get("baseUrl"));
        assertNull(config.get("upstream"));
        List<?> tools = (List<?>) config.get("tools");
        assertEquals(1, tools.size());
        assertEquals("GET", ((Map<?, ?>) tools.get(0)).get("method"));
        assertEquals("/x", ((Map<?, ?>) tools.get(0)).get("path"));
        // 不带 cookie 时不碰加密器
        verify(cipher, never()).encrypt(any(McpServiceEntity.class), anyString());
    }

    @Test
    void saveCreateEncryptsCookieWhenPresent() {
        when(data.byCode(TENANT, "svc1", true)).thenReturn(null);
        ServiceSaveParam withCookie = param();
        withCookie.setAuthType("cookie");
        withCookie.setCookie("SESSION=abc");
        service.save(withCookie, true, TENANT, ACTOR);
        // cookie 信封序列化为 {"type":"cookie","cookie":"SESSION=abc"} 后整体加密落列
        verify(cipher).encrypt(any(McpServiceEntity.class),
                eq("{\"type\":\"cookie\",\"cookie\":\"SESSION=abc\"}"));
    }

    @Test
    void saveCreateRejectsExistingCode() {
        when(data.byCode(TENANT, "svc1", true)).thenReturn(row(McpServiceEntity.STATUS_DRAFT, null));
        ServiceHubException e = assertThrows(ServiceHubException.class,
                () -> service.save(param(), true, TENANT, ACTOR));
        assertEquals(54003, e.getCode());
    }

    @Test
    void saveUpdateRejectsMissingCode() {
        when(data.byCode(TENANT, "svc1", true)).thenReturn(null);
        ServiceHubException e = assertThrows(ServiceHubException.class,
                () -> service.save(param(), false, TENANT, ACTOR));
        assertEquals(54002, e.getCode());
    }

    @Test
    void saveRejectsInvalidConfiguration() {
        when(data.byCode(TENANT, "svc1", true)).thenReturn(null);
        ServiceSaveParam bad = param();
        bad.setBaseUrl("ftp://bad");
        ServiceHubException e = assertThrows(ServiceHubException.class,
                () -> service.save(bad, true, TENANT, ACTOR));
        assertEquals(54005, e.getCode());
    }

    @Test
    void saveRejectsToolNameTakenByOtherService() {
        when(data.byCode(TENANT, "svc1", true)).thenReturn(null);
        McpServiceEntity other = row(McpServiceEntity.STATUS_DRAFT, null);
        other.setId(2L);
        other.setCode("svc2");
        when(data.listAll(TENANT)).thenReturn(Collections.singletonList(other));
        ServiceHubException e = assertThrows(ServiceHubException.class,
                () -> service.save(param(), true, TENANT, ACTOR));
        assertEquals(54004, e.getCode());
        assertTrue(e.getMessage().contains("t1"));
    }

    @Test
    void saveSkipsSelfPublishedNamesInRegistryConflictCheck() {
        // 已发布服务在注册表里占着自己的工具名，编辑保存不与自身冲突
        when(data.byCode(TENANT, "svc1", true)).thenReturn(
                row(McpServiceEntity.STATUS_PUBLISHED, CONFIG));
        when(data.listAll(TENANT)).thenReturn(new ArrayList<McpServiceEntity>());
        registry.tool("t1").description("self").inputSchema("{}").register(args -> "x");
        ServiceInfo info = service.save(param(), false, TENANT, ACTOR);
        assertEquals("svc1", info.getCode());
    }

    @Test
    void saveRejectsToolNameTakenByPlatformTool() {
        when(data.byCode(TENANT, "svc1", true)).thenReturn(null);
        when(data.listAll(TENANT)).thenReturn(new ArrayList<McpServiceEntity>());
        registry.tool("t1").description("platform").inputSchema("{}").register(args -> "x");
        ServiceHubException e = assertThrows(ServiceHubException.class,
                () -> service.save(param(), true, TENANT, ACTOR));
        assertEquals(54004, e.getCode());
    }

    // ------------------------------------------------------ hasUnpublishedChanges

    @Test
    void publishedRowWithoutDraftChangeHasNoUnpublishedChanges() {
        when(data.byCode(TENANT, "svc1", false))
                .thenReturn(row(McpServiceEntity.STATUS_PUBLISHED, CONFIG));
        ServiceInfo info = service.detail("svc1", TENANT);
        assertFalse(info.isHasUnpublishedChanges());
        assertNotNull(info.getDraftConfig());
        assertNotNull(info.getPublishedConfig());
        assertEquals("http://127.0.0.1:1", info.getBaseUrl());
        assertEquals(1, info.getToolCount());
        assertFalse(info.isCookieConfigured());
    }

    @Test
    void savingDraftOnPublishedServiceFlipsHasUnpublishedChanges() {
        when(data.byCode(TENANT, "svc1", true))
                .thenReturn(row(McpServiceEntity.STATUS_PUBLISHED, CONFIG));
        when(data.listAll(TENANT)).thenReturn(new ArrayList<McpServiceEntity>());
        ServiceSaveParam changed = param();
        changed.getTools().get(0).setPath("/y");
        ServiceInfo info = service.save(changed, false, TENANT, ACTOR);
        assertTrue(info.isHasUnpublishedChanges());
    }

    @Test
    void savingIdenticalDraftOnPublishedServiceKeepsCleanState() {
        when(data.byCode(TENANT, "svc1", true))
                .thenReturn(row(McpServiceEntity.STATUS_PUBLISHED, CONFIG));
        when(data.listAll(TENANT)).thenReturn(new ArrayList<McpServiceEntity>());
        ServiceInfo info = service.save(param(), false, TENANT, ACTOR);
        assertFalse(info.isHasUnpublishedChanges());
    }

    // ---------------------------------------------------------------- publish

    @Test
    void publishSnapshotsDraftAndRegistersTools() {
        McpServiceEntity row = row(McpServiceEntity.STATUS_DRAFT, null);
        when(data.byCode(TENANT, "svc1", true)).thenReturn(row);
        when(data.listPublished()).thenReturn(Collections.singletonList(row));

        ServiceInfo info = service.publish("svc1", TENANT, ACTOR);
        assertEquals(McpServiceEntity.STATUS_PUBLISHED, info.getStatus());
        assertNotNull(info.getPublishTime());
        verify(data).changeStatus(eq(TENANT), eq("svc1"),
                eq(McpServiceEntity.STATUS_PUBLISHED), eq(CONFIG), any(java.time.LocalDateTime.class),
                eq(ACTOR));
        // 注册表里真的挂上了工具，server 归属是 servicehub
        assertTrue(registry.hasTool("t1"));
        assertEquals(ServiceHubToolRegistrar.SERVER_NAME, registry.lookup("t1").serverName);
    }

    @Test
    void publishRejectsInvalidDraftConfig() {
        McpServiceEntity row = row(McpServiceEntity.STATUS_DRAFT, null);
        row.setDraftConfig("{\"tools\":\"not-a-list\"}");
        when(data.byCode(TENANT, "svc1", true)).thenReturn(row);
        ServiceHubException e = assertThrows(ServiceHubException.class,
                () -> service.publish("svc1", TENANT, ACTOR));
        assertEquals(54005, e.getCode());
        verify(data, never()).changeStatus(anyString(), anyString(), anyString(), anyString(),
                any(), anyString());
    }

    @Test
    void publishRejectsMissingService() {
        when(data.byCode(TENANT, "svc1", true)).thenReturn(null);
        ServiceHubException e = assertThrows(ServiceHubException.class,
                () -> service.publish("svc1", TENANT, ACTOR));
        assertEquals(54002, e.getCode());
    }

    // ------------------------------------------------------- disable / enable

    @Test
    void disableUnregistersTools() {
        McpServiceEntity row = row(McpServiceEntity.STATUS_PUBLISHED, CONFIG);
        when(data.byCode(TENANT, "svc1", true)).thenReturn(row);
        when(data.listPublished()).thenReturn(Collections.singletonList(row))
                .thenReturn(new ArrayList<McpServiceEntity>());
        service.publish("svc1", TENANT, ACTOR);
        assertTrue(registry.hasTool("t1"));

        service.disable("svc1", TENANT, ACTOR);
        verify(data).changeStatus(eq(TENANT), eq("svc1"),
                eq(McpServiceEntity.STATUS_DISABLED), isNull(), isNull(), eq(ACTOR));
        assertFalse(registry.hasTool("t1"));
    }

    @Test
    void disableRejectsAlreadyDisabled() {
        when(data.byCode(TENANT, "svc1", true))
                .thenReturn(row(McpServiceEntity.STATUS_DISABLED, CONFIG));
        ServiceHubException e = assertThrows(ServiceHubException.class,
                () -> service.disable("svc1", TENANT, ACTOR));
        assertEquals(54001, e.getCode());
    }

    @Test
    void enableRejectsNonDisabledState() {
        when(data.byCode(TENANT, "svc1", true))
                .thenReturn(row(McpServiceEntity.STATUS_PUBLISHED, CONFIG));
        ServiceHubException e = assertThrows(ServiceHubException.class,
                () -> service.enable("svc1", TENANT, ACTOR));
        assertEquals(54001, e.getCode());
    }

    @Test
    void enableRejectsEmptySnapshot() {
        when(data.byCode(TENANT, "svc1", true))
                .thenReturn(row(McpServiceEntity.STATUS_DISABLED, null));
        ServiceHubException e = assertThrows(ServiceHubException.class,
                () -> service.enable("svc1", TENANT, ACTOR));
        assertEquals(54008, e.getCode());
    }

    @Test
    void enableReRegistersPublishedSnapshot() {
        McpServiceEntity row = row(McpServiceEntity.STATUS_PUBLISHED, CONFIG);
        when(data.byCode(TENANT, "svc1", true)).thenReturn(row);
        when(data.listPublished()).thenReturn(Collections.singletonList(row))
                .thenReturn(new ArrayList<McpServiceEntity>())
                .thenReturn(Collections.singletonList(row));
        service.publish("svc1", TENANT, ACTOR);
        service.disable("svc1", TENANT, ACTOR);
        // changeStatus 的库内翻转在 mock 外手动模拟
        row.setStatus(McpServiceEntity.STATUS_DISABLED);
        service.enable("svc1", TENANT, ACTOR);
        verify(data).changeStatus(eq(TENANT), eq("svc1"),
                eq(McpServiceEntity.STATUS_PUBLISHED), isNull(), isNull(), eq(ACTOR));
        assertTrue(registry.hasTool("t1"));
    }

    // ---------------------------------------------------------------- debug

    @Test
    void debugUsesDraftConfigAndKeepsRealStatus() throws IOException {
        when(data.byCode(TENANT, "svc1", false))
                .thenReturn(row(McpServiceEntity.STATUS_PUBLISHED, CONFIG));
        stubAuthExchange(new UpstreamResult(404, "nope", false));
        DebugInfo debug = service.debug("svc1", "t1",
                new LinkedHashMap<String, Object>(), TENANT);
        assertEquals(404, debug.getStatus());
        assertEquals("nope", debug.getBody());
        assertFalse(debug.isTruncated());
        assertNull(debug.getMessage());
    }

    @Test
    void debugReportsMissingToolAndNetworkErrors() throws IOException {
        when(data.byCode(TENANT, "svc1", false))
                .thenReturn(row(McpServiceEntity.STATUS_PUBLISHED, CONFIG));
        DebugInfo missing = service.debug("svc1", "ghost",
                new LinkedHashMap<String, Object>(), TENANT);
        assertEquals(0, missing.getStatus());
        assertTrue(missing.getMessage().contains("工具不存在"));

        when(executor.exchange(any(), any(), any(),
                org.mockito.ArgumentMatchers.<Map<String, String>>any()))
                .thenThrow(new IOException("boom"));
        stubAuthExchange(null);
        DebugInfo net = service.debug("svc1", "t1", new LinkedHashMap<String, Object>(), TENANT);
        assertEquals(0, net.getStatus());
        assertTrue(net.getMessage().contains("网络错误"));
    }

    /** 调试走 McpUpstreamAuth（NONE 形态直通），stub 掉鉴权解析与带鉴权执行。 */
    private void stubAuthExchange(UpstreamResult result) throws IOException {
        when(auth.resolve(any(McpServiceEntity.class))).thenReturn(McpUpstreamAuth.noneAuth());
        when(auth.exchange(any(McpUpstreamExecutor.class), any(), any(), any(),
                anyString(), anyString(), any(), org.mockito.ArgumentMatchers.anyBoolean()))
                .thenReturn(result);
    }

    @Test
    void pageGuardsBounds() {
        ServiceHubException e = assertThrows(ServiceHubException.class,
                () -> service.page(0, 20, null, null, TENANT));
        assertEquals(54001, e.getCode());
        ServiceHubException tooBig = assertThrows(ServiceHubException.class,
                () -> service.page(1, 101, null, null, TENANT));
        assertEquals(54001, tooBig.getCode());
        when(data.page(TENANT, "svc", null, 1, 20)).thenReturn(new Page<McpServiceEntity>(1, 20));
        assertEquals(0, service.page(1, 20, "svc", null, TENANT).getTotal());
    }
}
