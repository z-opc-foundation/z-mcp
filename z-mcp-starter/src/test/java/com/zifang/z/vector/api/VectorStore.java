package com.zifang.z.vector.api;

import java.util.List;

/** 测试夹具：与 z-vector-api 真实 VectorStore 同 FQCN 的精简接口。 */
public interface VectorStore extends AutoCloseable {

    List<String> listCollections();

    void createCollection(String name, int dimension);

    boolean hasCollection(String name);

    @Override
    void close();
}
