package com.zifang.z.llm.gateway.core.service;

/** 测试夹具：与 z-llm-gateway 真实 EmbeddingService 同 FQCN。 */
public class EmbeddingService {

    public String embed(String input) {
        return "vec:" + input;
    }
}
