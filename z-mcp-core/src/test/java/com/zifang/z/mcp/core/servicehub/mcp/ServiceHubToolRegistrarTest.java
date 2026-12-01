package com.zifang.z.mcp.core.servicehub.mcp;

import com.zifang.z.mcp.core.registry.McpRegistry;
import com.zifang.z.mcp.core.servicehub.ServiceHubProperties;
import com.zifang.z.mcp.core.servicehub.domain.McpServiceDataService;
import com.zifang.z.mcp.core.servicehub.domain.McpServiceEntity;
import com.zifang.z.mcp.core.servicehub.executor.McpUpstreamExecutor;
import com.zifang.z.mcp.core.servicehub.security.ServiceHubCredentialCipher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 动态工具挂载：发布快照 → 注册表；重发布先注销再注册（schema/描述跟着换）；
 * 停用后工具消失；与平台内置工具撞名时按 McpRegistry 规则加 servicehub__ 前缀。
 */
class ServiceHubToolRegistrarTest {

    private static final String CONFIG_V1 =
            "{\"baseUrl\":\"http://a\",\"tools\":[{\"name\":\"t1\",\"description\":\"v1\","
                    + "\"schema\":{\"type\":\"object\"},\"method\":\"GET\",\"path\":\"/x\"}]}";
    private static final String CONFIG_V2 =
            "{\"baseUrl\":\"http://a\",\"tools\":[{\"name\":\"t1\",\"description\":\"v2\","
                    + "\"schema\":{\"type\":\"object\",\"properties\":{\"q\":{\"type\":\"string\"}}},"
                    + "\"method\":\"POST\",\"path\":\"/y\"}]}";

    private McpServiceDataService data;
    private McpRegistry registry;
    private ServiceHubToolRegistrar registrar;

    @BeforeEach
    void setUp() {
        data = mock(McpServiceDataService.class);
        registry = new McpRegistry();
        registrar = new ServiceHubToolRegistrar(registry, data,
                new McpUpstreamExecutor(new ServiceHubProperties()),
                new ServiceHubCredentialCipher(new ServiceHubProperties()),
                new ServiceHubProperties());
    }

    private static McpServiceEntity published(String code, String config) {
        McpServiceEntity row = new McpServiceEntity();
        row.setId(1L);
        row.setTenantCode("default");
        row.setCode(code);
        row.setStatus(McpServiceEntity.STATUS_PUBLISHED);
        row.setPublishedConfig(config);
        return row;
    }

    @Test
    void refreshRegistersAndReplacesAndRemoves() {
        McpServiceEntity row = published("svc1", CONFIG_V1);
        List<McpServiceEntity> rows = new ArrayList<McpServiceEntity>(
                Collections.singletonList(row));
        when(data.listPublished()).thenReturn(rows);

        registrar.refresh();
        assertTrue(registry.hasTool("t1"));
        assertEquals("v1", registry.lookup("t1").description);
        assertEquals(ServiceHubToolRegistrar.SERVER_NAME, registry.lookup("t1").serverName);

        // 重发布：先注销再注册，描述/schema 跟着换
        row.setPublishedConfig(CONFIG_V2);
        registrar.refresh();
        assertTrue(registry.hasTool("t1"));
        assertEquals("v2", registry.lookup("t1").description);
        assertEquals(1, registry.toolCount());

        // 停用（published 清单不再含它）：工具从注册表消失
        rows.clear();
        registrar.refresh();
        assertFalse(registry.hasTool("t1"));
        assertEquals(0, registry.toolCount());
    }

    @Test
    void collidingNameGetsServicehubPrefix() {
        // 平台自有工具先占了 t1
        registry.tool("t1").description("platform").inputSchema("{}").register(args -> "x");
        List<McpServiceEntity> rows = new ArrayList<McpServiceEntity>(
                Collections.singletonList(published("svc1", CONFIG_V1)));
        when(data.listPublished()).thenReturn(rows);
        registrar.refresh();
        // McpRegistry 撞名规则：非内置工具加 server__ 前缀（NAMESPACE_SEPARATOR="__"）
        assertTrue(registry.hasTool("servicehub__t1"));
        assertEquals("platform", registry.lookup("t1").description);
        assertEquals(2, registry.toolCount());

        // 注销只动自己的生效名，平台工具还在
        rows.clear();
        registrar.refresh();
        assertFalse(registry.hasTool("servicehub__t1"));
        assertTrue(registry.hasTool("t1"));
    }

    @Test
    void crossServiceDuplicateKeepsFirstService() {
        when(data.listPublished()).thenReturn(java.util.Arrays.asList(
                published("svc1", CONFIG_V1), published("svc2", CONFIG_V1)));
        registrar.refresh();
        assertTrue(registry.hasTool("t1"));
        // 工具面只有一份，归属是先登记的服务
        assertEquals(ServiceHubToolRegistrar.SERVER_NAME, registry.lookup("t1").serverName);
    }

    @Test
    void destroyUnregistersEverything() {
        when(data.listPublished()).thenReturn(Collections.singletonList(published("svc1", CONFIG_V1)));
        registrar.refresh();
        assertTrue(registry.hasTool("t1"));
        registrar.destroy();
        assertFalse(registry.hasTool("t1"));
    }
}
