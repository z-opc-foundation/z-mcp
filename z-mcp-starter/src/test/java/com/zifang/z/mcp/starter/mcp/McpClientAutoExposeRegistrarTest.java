package com.zifang.z.mcp.starter.mcp;

import com.zifang.z.demo.client.DemoClient;
import com.zifang.z.demo.client.DemoClientImpl;
import com.zifang.z.mcp.core.registry.McpRegistry;
import com.zifang.z.mcp.starter.autoconfig.ZMcpAutoConfiguration;
import com.zifang.z.mcp.starter.mcp.define.McpAccessPolicy;
import com.zifang.z.mcp.starter.mcp.define.McpToolException;
import org.junit.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class McpClientAutoExposeRegistrarTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    JacksonAutoConfiguration.class, ZMcpAutoConfiguration.class))
            .withBean(DemoClient.class, DemoClientImpl::new);

    @Test
    public void client_bean_methods_are_auto_registered_as_tools() {
        runner.withPropertyValues("z.mcp.enabled=true").run(ctx -> {
            McpRegistry registry = ctx.getBean(McpRegistry.class);
            assertTrue(ctx.containsBean("mcpClientAutoExposeRegistrar"));
            assertTrue(registry.hasTool("demo_echo"));
            assertTrue(registry.hasTool("demo_tags"));
            assertTrue(registry.hasTool("demo_filter"));
            assertTrue(registry.hasTool("demo_ping"));
            assertTrue(registry.hasTool("demo_ping_2"));
            assertTrue(registry.hasTool("demo_getStatus"));
            assertTrue(registry.hasTool("demo_fail"));
            assertFalse("Consumer 参数不可绑定，必须跳过", registry.hasTool("demo_withConsumer"));
            assertFalse("生命周期方法必须跳过", registry.hasTool("demo_close"));
        });
    }

    @Test
    public void tool_schema_and_binding_work_by_parameter_name() throws Exception {
        runner.withPropertyValues("z.mcp.enabled=true").run(ctx -> {
            McpRegistry registry = ctx.getBean(McpRegistry.class);
            McpRegistry.ToolEntry echo = registry.lookup("demo_echo");
            assertNotNull(echo);
            assertTrue(echo.schemaJson.contains("\"text\":{\"type\":\"string\"}"));
            assertTrue(echo.schemaJson.contains("\"count\":{\"type\":\"integer\"}"));
            assertTrue(echo.schemaJson.contains("\"required\":[\"text\",\"count\"]"));

            Map<String, Object> args = new LinkedHashMap<String, Object>();
            args.put("text", "ab");
            args.put("count", 3);
            assertEquals("ababab", echo.executor.execute(args));

            List<String> tags = new ArrayList<String>(Arrays.asList("a", "b"));
            Map<String, Object> listArgs = new LinkedHashMap<String, Object>();
            listArgs.put("values", tags);
            Object tagResult = registry.lookup("demo_tags").executor.execute(listArgs);
            assertTrue(tagResult instanceof List);
            assertEquals(Arrays.asList("a", "b"), tagResult);

            Map<String, Object> query = new LinkedHashMap<String, Object>();
            query.put("k", "v");
            Map<String, Object> filterArgs = new LinkedHashMap<String, Object>();
            filterArgs.put("query", query);
            Object filterResult = registry.lookup("demo_filter").executor.execute(filterArgs);
            assertTrue(filterResult instanceof Map);
            assertEquals("v", ((Map<?, ?>) filterResult).get("k"));
            assertEquals(Boolean.TRUE, ((Map<?, ?>) filterResult).get("seen"));
        });
    }

    @Test
    public void overloads_and_readonly_annotations_are_stable() throws Exception {
        runner.withPropertyValues("z.mcp.enabled=true").run(ctx -> {
            McpRegistry registry = ctx.getBean(McpRegistry.class);
            Map<String, Object> noArgs = new LinkedHashMap<String, Object>();
            assertEquals("pong", registry.lookup("demo_ping").executor.execute(noArgs));
            Map<String, Object> withText = new LinkedHashMap<String, Object>();
            withText.put("message", "hi");
            assertEquals("pong:hi", registry.lookup("demo_ping_2").executor.execute(withText));

            McpRegistry.ToolEntry status = registry.lookup("demo_getStatus");
            assertNotNull(status.annotations);
            assertEquals(Boolean.TRUE, status.annotations.getReadOnlyHint());
            assertEquals(Boolean.FALSE, status.annotations.getDestructiveHint());

            McpRegistry.ToolEntry echo = registry.lookup("demo_echo");
            assertEquals(Boolean.FALSE, echo.annotations.getReadOnlyHint());
            assertEquals(Boolean.TRUE, echo.annotations.getDestructiveHint());
        });
    }

    @Test
    public void execution_failure_is_wrapped_into_tool_exception() {
        runner.withPropertyValues("z.mcp.enabled=true").run(ctx -> {
            McpRegistry registry = ctx.getBean(McpRegistry.class);
            try {
                registry.lookup("demo_fail").executor.execute(new LinkedHashMap<String, Object>());
                fail("期望工具执行失败");
            } catch (McpToolException e) {
                assertEquals("工具执行失败", e.getMessage());
            }
        });
    }

    @Test
    public void missing_required_argument_reports_clear_error() {
        runner.withPropertyValues("z.mcp.enabled=true").run(ctx -> {
            McpRegistry registry = ctx.getBean(McpRegistry.class);
            try {
                registry.lookup("demo_echo").executor.execute(new LinkedHashMap<String, Object>());
                fail("期望缺少参数报错");
            } catch (McpToolException e) {
                assertTrue(e.getMessage().contains("count"));
            }
        });
    }

    @Test
    public void existing_tool_name_is_not_overwritten() throws Exception {
        McpRegistry registry = new McpRegistry();
        registry.tool("demo_echo").description("keep").inputSchema("{\"type\":\"object\"}")
                .register(args -> "keep");
        McpClientAutoExposeRegistrar registrar = new McpClientAutoExposeRegistrar(null, registry);
        registrar.registerBean(new DemoClientImpl());
        assertEquals("keep",
                registry.lookup("demo_echo").executor.execute(new LinkedHashMap<String, Object>()));
        assertTrue("撞名的方法应让位为 demo_echo_2", registry.hasTool("demo_echo_2"));
    }

    @Test
    public void auto_expose_can_be_disabled_by_property() {
        runner.withPropertyValues("z.mcp.enabled=true", "z.mcp.client-tools.enabled=false").run(ctx -> {
            McpRegistry registry = ctx.getBean(McpRegistry.class);
            assertFalse(registry.hasTool("demo_echo"));
            assertFalse(ctx.containsBean("mcpClientAutoExposeRegistrar"));
            assertFalse(ctx.containsBean("mcpClientToolsAccessPolicy"));
        });
    }

    @Test
    public void client_tools_are_allowed_for_authenticated_ak_only() {
        runner.withPropertyValues("z.mcp.enabled=true").run(ctx -> {
            McpAccessPolicy policy = ctx.getBean(McpClientToolsAccessPolicy.class);
            com.zifang.z.mcp.core.servicehub.ak.McpAkContext.clear();
            assertFalse("未认证 AK 不得放行 client 工具", policy.isAuthenticated());
            com.zifang.z.mcp.core.servicehub.ak.McpAkContext.set(
                    new com.zifang.z.mcp.core.servicehub.ak.McpAkIdentity(
                            "ak-1", "t1", "n", "a*m", "SYSTEM", "u1", "U"));
            try {
                assertTrue(policy.isAuthenticated());
                assertTrue(policy.isAllowed("demo_echo"));
                assertFalse("非 client 域工具不归本策略管", policy.isAllowed("kb_search"));
            } finally {
                com.zifang.z.mcp.core.servicehub.ak.McpAkContext.clear();
            }
        });
    }

    @Test
    public void non_client_package_beans_are_ignored() {
        runner.withPropertyValues("z.mcp.enabled=true")
                .withBean("plainBean", PlainService.class, PlainService::new)
                .run(ctx -> {
                    McpRegistry registry = ctx.getBean(McpRegistry.class);
                    assertFalse(registry.hasTool("plain_hello"));
                });
    }

    public static class PlainService {
        public String hello() {
            return "hi";
        }
    }
}
