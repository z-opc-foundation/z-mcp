package com.zifang.z.oss.spring.template;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/** 测试夹具：与 z-oss 真实 OssTemplate 同 FQCN / 同签名面（不引入编译依赖）。 */
public class OssTemplate {

    public String putObject(String bucket, String key, InputStream in, long size, String contentType) {
        return "put:" + bucket + "/" + key;
    }

    public InputStream getObject(String bucket, String key) {
        return null;
    }

    public boolean exists(String bucket, String key) {
        return "b".equals(bucket) && "k".equals(key);
    }

    public List<String> list(String bucket) {
        List<String> keys = new ArrayList<String>();
        keys.add(bucket + "/k");
        return keys;
    }
}
