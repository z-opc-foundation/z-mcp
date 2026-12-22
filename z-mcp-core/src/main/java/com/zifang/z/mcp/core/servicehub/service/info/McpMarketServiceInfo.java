package com.zifang.z.mcp.core.servicehub.service.info;

import java.time.LocalDateTime;
import java.util.List;

/** 连接市场服务卡片：面向普通用户的已发布服务投影，不含上游地址与凭据配置。 */
public class McpMarketServiceInfo {

    private String code;
    private String name;
    private String description;
    private int toolCount;
    private LocalDateTime publishTime;
    /** 平台内置工具组（非连接管理发布的代理服务），所有有效 AK 均可调用 */
    private boolean builtin;
    /** 当前登录人创建；「我的连接」按此过滤 */
    private boolean createdByMe;
    private List<McpMarketToolInfo> tools;

    public String getCode() {
        return code;
    }

    public void setCode(String code) {
        this.code = code;
    }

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

    public int getToolCount() {
        return toolCount;
    }

    public void setToolCount(int toolCount) {
        this.toolCount = toolCount;
    }

    public LocalDateTime getPublishTime() {
        return publishTime;
    }

    public void setPublishTime(LocalDateTime publishTime) {
        this.publishTime = publishTime;
    }

    public boolean isBuiltin() {
        return builtin;
    }

    public void setBuiltin(boolean builtin) {
        this.builtin = builtin;
    }

    public boolean isCreatedByMe() {
        return createdByMe;
    }

    public void setCreatedByMe(boolean createdByMe) {
        this.createdByMe = createdByMe;
    }

    public List<McpMarketToolInfo> getTools() {
        return tools;
    }

    public void setTools(List<McpMarketToolInfo> tools) {
        this.tools = tools;
    }
}
