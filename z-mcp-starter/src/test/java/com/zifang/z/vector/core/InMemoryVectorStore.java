package com.zifang.z.vector.core;

import com.zifang.z.vector.api.VectorStore;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** 测试夹具：与 z-vector 真实 InMemoryVectorStore 同 FQCN（实现 VectorStore 接口）。 */
public class InMemoryVectorStore implements VectorStore {

    private final Set<String> collections = new LinkedHashSet<String>();

    @Override
    public List<String> listCollections() {
        return new ArrayList<String>(collections);
    }

    @Override
    public void createCollection(String name, int dimension) {
        collections.add(name + ":" + dimension);
    }

    @Override
    public boolean hasCollection(String name) {
        return collections.contains(name);
    }

    @Override
    public void close() {
    }
}
