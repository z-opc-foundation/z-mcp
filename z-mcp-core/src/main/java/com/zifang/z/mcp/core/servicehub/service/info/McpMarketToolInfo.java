package com.zifang.z.mcp.core.servicehub.service.info;

import java.util.Map;

/** 连接市场里的工具预览：只放名称、说明与入参结构，不含上游路由与请求模板。 */
public class McpMarketToolInfo {

    private String name;
    private String description;
    private Map<String, Object> schema;

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public Map<String, Object> getSchema() {
        return schema;
    }

    public void setSchema(Map<String, Object> schema) {
        this.schema = schema;
    }
}
