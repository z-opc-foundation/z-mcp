package com.zifang.z.search.core;

import java.util.LinkedHashMap;
import java.util.Map;

/** 测试夹具：与 z-search 真实 SearchEngine 同 FQCN / 同签名面。 */
public class SearchEngine {

    public Map<String, Object> search(String indexExpr, Map<String, Object> request) {
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("index", indexExpr);
        out.put("hits", Integer.valueOf(0));
        return out;
    }

    public boolean indexExists(String name) {
        return "idx".equals(name);
    }

    public void close() {
    }
}
