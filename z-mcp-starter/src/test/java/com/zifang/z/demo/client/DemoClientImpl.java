package com.zifang.z.demo.client;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class DemoClientImpl implements DemoClient {

    @Override
    public String echo(String text, int count) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < count; i++) {
            sb.append(text);
        }
        return sb.toString();
    }

    @Override
    public List<String> tags(List<String> values) {
        return values == null ? new ArrayList<String>() : new ArrayList<String>(values);
    }

    @Override
    public Map<String, Object> filter(Map<String, Object> query) {
        Map<String, Object> copy = new LinkedHashMap<String, Object>();
        if (query != null) {
            copy.putAll(query);
        }
        copy.put("seen", Boolean.TRUE);
        return copy;
    }

    @Override
    public String ping() {
        return "pong";
    }

    @Override
    public String ping(String message) {
        return "pong:" + message;
    }

    @Override
    public String getStatus(String id) {
        return "ok:" + id;
    }

    @Override
    public String withConsumer(java.util.function.Consumer<String> consumer) {
        return "never";
    }

    @Override
    public void close() {
    }

    @Override
    public String fail() {
        throw new IllegalStateException("boom");
    }
}
