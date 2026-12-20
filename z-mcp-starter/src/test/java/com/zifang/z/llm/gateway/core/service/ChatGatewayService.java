package com.zifang.z.llm.gateway.core.service;

import java.util.function.Consumer;

/** 测试夹具：与 z-llm-gateway 真实 ChatGatewayService 同 FQCN / 同签名面。 */
public class ChatGatewayService {

    public String chat(String model) {
        return "reply:" + model;
    }

    public String streamChat(String model, Consumer<String> onChunk) {
        return "stream:" + model;
    }

    public void setRelay(Object relay) {
    }
}
