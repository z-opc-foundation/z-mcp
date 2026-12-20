package com.zifang.z.mq.spring.template;

import com.zifang.z.mq.client.producer.DefaultMQProducer;

/** 测试夹具：与 z-mq 真实 ZmqTemplate 同 FQCN / 同签名面。 */
public class ZmqTemplate {

    private final DefaultMQProducer producer = new DefaultMQProducer();

    public String syncSend(String topic, String body) {
        return "sent:" + topic + ":" + body;
    }

    public void sendOneway(String topic, String body) {
    }

    public DefaultMQProducer getProducer() {
        return producer;
    }

    public void destroy() {
    }
}
