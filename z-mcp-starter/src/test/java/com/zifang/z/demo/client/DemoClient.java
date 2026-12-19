package com.zifang.z.demo.client;

import java.util.List;
import java.util.Map;

public interface DemoClient {

    String echo(String text, int count);

    List<String> tags(List<String> values);

    Map<String, Object> filter(Map<String, Object> query);

    String ping();

    String ping(String message);

    String getStatus(String id);

    String withConsumer(java.util.function.Consumer<String> consumer);

    void close();

    String fail();
}
