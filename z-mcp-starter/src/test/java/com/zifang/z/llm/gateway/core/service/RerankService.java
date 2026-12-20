package com.zifang.z.llm.gateway.core.service;

/** 测试夹具：与 z-llm-gateway 真实 RerankService 同 FQCN。 */
public class RerankService {

    public String rerank(String query) {
        return "ranked:" + query;
    }
}
