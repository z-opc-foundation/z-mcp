package com.zifang.z.mq.client.producer;

import java.util.function.Consumer;

/** 测试夹具：与 z-mq 真实 DefaultMQProducer 同 FQCN（无 client 接口的普通类）。 */
public class DefaultMQProducer {

    public String getProducerGroup() {
        return "test-group";
    }

    public String send(String topic, String body) {
        return "send:" + topic + ":" + body;
    }

    public void sendAsync(String topic, Consumer<String> callback) {
    }

    public void start() {
    }

    public void shutdown() {
    }
}
