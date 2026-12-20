package com.zifang.z.mcp.starter.mcp;

import com.zifang.z.demo.client.DemoClient;
import com.zifang.z.demo.client.DemoClientImpl;
import com.zifang.z.demo.template.FakeTemplate;
import com.zifang.z.llm.gateway.core.service.ChatGatewayService;
import com.zifang.z.llm.gateway.core.service.EmbeddingService;
import com.zifang.z.llm.gateway.core.service.RerankService;
import com.zifang.z.mcp.core.registry.McpRegistry;
import com.zifang.z.mcp.starter.autoconfig.ZMcpAutoConfiguration;
import com.zifang.z.mq.client.producer.DefaultMQProducer;
import com.zifang.z.mq.spring.template.ZmqTemplate;
import com.zifang.z.oss.spring.template.OssTemplate;
import com.zifang.z.search.core.SearchEngine;
import com.zifang.z.vector.api.VectorStore;
import com.zifang.z.vector.core.InMemoryVectorStore;
import org.junit.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.util.LinkedHashMap;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * 门面白名单自动暴露测试：覆盖 z-oss / z-mq / z-search / z-llm-gateway / z-vector 的
 * 中间件门面 bean（不引入这些仓的编译依赖，测试夹具与真实类同 FQCN）。
 */
public class McpFacadeAutoExposeTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    JacksonAutoConfiguration.class, ZMcpAutoConfiguration.class))
            .withBean("ossTemplate", OssTemplate.class, OssTemplate::new)
            .withBean("zmqTemplate", ZmqTemplate.class, ZmqTemplate::new)
            .withBean("zmqProducer", DefaultMQProducer.class, DefaultMQProducer::new)
            .withBean("searchEngine", SearchEngine.class, SearchEngine::new)
            .withBean("zLlmChatGatewayService", ChatGatewayService.class, ChatGatewayService::new)
            .withBean("zLlmEmbeddingService", EmbeddingService.class, EmbeddingService::new)
            .withBean("zLlmRerankService", RerankService.class, RerankService::new)
            .withBean("vectorStore", VectorStore.class, InMemoryVectorStore::new);

    @Test
    public void facade_beans_are_auto_exposed_with_readable_domains() {
        runner.withPropertyValues("z.mcp.enabled=true").run(ctx -> {
            McpRegistry registry = ctx.getBean(McpRegistry.class);
            assertTrue("OssTemplate -> oss", registry.hasTool("oss_exists"));
            assertTrue("OssTemplate -> oss", registry.hasTool("oss_list"));
            assertTrue("ZmqTemplate -> zmq", registry.hasTool("zmq_syncSend"));
            assertTrue("DefaultMQProducer -> mq", registry.hasTool("mq_send"));
            assertTrue("DefaultMQProducer -> mq", registry.hasTool("mq_getProducerGroup"));
            assertTrue("SearchEngine -> search", registry.hasTool("search_search"));
            assertTrue("SearchEngine -> search", registry.hasTool("search_indexExists"));
            assertTrue("ChatGatewayService -> chat", registry.hasTool("chat_chat"));
            assertTrue("EmbeddingService -> embedding", registry.hasTool("embedding_embed"));
            assertTrue("RerankService -> rerank", registry.hasTool("rerank_rerank"));
            // vectorStore 的 @Bean 声明类型是接口 VectorStore，实际实现是 InMemoryVectorStore
            assertTrue("InMemoryVectorStore -> vector", registry.hasTool("vector_listCollections"));
            assertTrue("InMemoryVectorStore -> vector", registry.hasTool("vector_createCollection"));
        });
    }

    @Test
    public void facade_methods_with_unbindable_params_or_stream_return_are_skipped() {
        runner.withPropertyValues("z.mcp.enabled=true").run(ctx -> {
            McpRegistry registry = ctx.getBean(McpRegistry.class);
            // InputStream 参数（类，不是接口）必须跳过，不能拖垮整个 bean
            assertFalse("InputStream 参数方法必须跳过", registry.hasTool("oss_putObject"));
            // InputStream 返回值无法表达为 JSON，整方法跳过
            assertFalse("InputStream 返回值方法必须跳过", registry.hasTool("oss_getObject"));
            // Consumer 函数式接口参数必须跳过
            assertFalse("Consumer 参数方法必须跳过", registry.hasTool("chat_streamChat"));
            assertFalse("Consumer 参数方法必须跳过", registry.hasTool("mq_sendAsync"));
            // 生命周期方法跳过
            assertFalse(registry.hasTool("zmq_destroy"));
            assertFalse(registry.hasTool("mq_start"));
            assertFalse(registry.hasTool("search_close"));
        });
    }

    @Test
    public void facade_tool_execution_and_schema_work() throws Exception {
        runner.withPropertyValues("z.mcp.enabled=true").run(ctx -> {
            McpRegistry registry = ctx.getBean(McpRegistry.class);
            McpRegistry.ToolEntry ossExists = registry.lookup("oss_exists");
            assertNotNull(ossExists);
            assertEquals(McpClientAutoExposeRegistrar.SERVER_NAME, ossExists.serverName);
            assertTrue(ossExists.schemaJson.contains("\"bucket\":{\"type\":\"string\"}"));
            assertTrue(ossExists.schemaJson.contains("\"key\":{\"type\":\"string\"}"));

            java.util.Map<String, Object> args = new LinkedHashMap<String, Object>();
            args.put("bucket", "b");
            args.put("key", "k");
            assertEquals(Boolean.TRUE, ossExists.executor.execute(args));
            assertTrue(ossExists.annotations.getReadOnlyHint());

            java.util.Map<String, Object> sendArgs = new LinkedHashMap<String, Object>();
            sendArgs.put("topic", "t1");
            sendArgs.put("body", "hello");
            assertEquals("sent:t1:hello", registry.lookup("zmq_syncSend").executor.execute(sendArgs));
            assertEquals("send:t1:hello", registry.lookup("mq_send").executor.execute(sendArgs));
        });
    }

    @Test
    public void non_facade_beans_are_not_exposed() {
        runner.withPropertyValues("z.mcp.enabled=true")
                .withBean("fakeTemplate", FakeTemplate.class, FakeTemplate::new)
                .withBean("coreHelper", NotAFacade.class, NotAFacade::new)
                .run(ctx -> {
                    McpRegistry registry = ctx.getBean(McpRegistry.class);
                    assertFalse("非白名单 template bean 不得误暴露", registry.hasTool("faketemplate_hello"));
                    assertFalse("同包非白名单类不得误暴露", registry.hasTool("notafacade_hello"));
                    assertFalse(registry.hasTool("not_a_facade_hello"));
                });
    }

    @Test
    public void facades_can_be_disabled_while_client_beans_stay_enabled() {
        runner.withPropertyValues("z.mcp.enabled=true", "z.mcp.client-tools.facades-enabled=false")
                .withBean(DemoClient.class, DemoClientImpl::new)
                .run(ctx -> {
                    McpRegistry registry = ctx.getBean(McpRegistry.class);
                    assertTrue("client 自动暴露不受门面开关影响", registry.hasTool("demo_echo"));
                    assertFalse(registry.hasTool("oss_exists"));
                    assertFalse(registry.hasTool("zmq_syncSend"));
                    assertFalse(registry.hasTool("search_search"));
                    assertFalse(registry.hasTool("chat_chat"));
                    assertFalse(registry.hasTool("vector_listCollections"));
                });
    }

    @Test
    public void master_switch_still_disables_facades() {
        runner.withPropertyValues("z.mcp.enabled=true", "z.mcp.client-tools.enabled=false").run(ctx -> {
            McpRegistry registry = ctx.getBean(McpRegistry.class);
            assertFalse(registry.hasTool("oss_exists"));
            assertFalse(registry.hasTool("zmq_syncSend"));
            assertFalse(ctx.containsBean("mcpClientAutoExposeRegistrar"));
        });
    }

    @Test
    public void whitelist_entry_is_exact_fqcn_not_class_name_only() {
        assertNotNull(McpClientAutoExposeRegistrar.facadeOf(OssTemplate.class));
        assertEquals("oss", McpClientAutoExposeRegistrar.domainOf(OssTemplate.class));
        assertEquals("mq", McpClientAutoExposeRegistrar.domainOf(DefaultMQProducer.class));
        assertEquals("vector", McpClientAutoExposeRegistrar.domainOf(InMemoryVectorStore.class));
        // 同简单类名但不在白名单包里的类不命中
        assertTrue(McpClientAutoExposeRegistrar.facadeOf(NotAFacade.class) == null);
        assertTrue(McpClientAutoExposeRegistrar.facadeOf(FakeTemplate.class) == null);
    }

    /** 同处 com.zifang.z.search.core 包但不在白名单的普通类。 */
    public static class NotAFacade {
        public String hello() {
            return "hi";
        }
    }
}
