package com.zifang.z.mcp.core.servicehub.service.info;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * MCP 服务视图（前端契约字段逐一对齐）；Cookie 不出现，只回是否已配置。
 */
public class ServiceInfo {

    private String code;
    private String name;
    private String description;
    /** DRAFT | PUBLISHED | DISABLED */
    private String status;
    /** 上游基址，取自草稿配置 */
    private String baseUrl;
    /** 草稿配置的工具数 */
    private int toolCount;
    /** Cookie 是否已配置（不回显明文/密文）；与 credentialConfigured 同值，前端契约保留 */
    private boolean cookieConfigured;
    /** 凭据是否已配置（不回显明文/密文） */
    private boolean credentialConfigured;
    /** 上游鉴权方式：none/cookie/password/ak；空=历史行 */
    private String authType;
    /** 创建人主体 ID，清单归属列用；存量行为空 */
    private String ownerId;
    /** 创建人展示名；存量行或取不到名字时为空 */
    private String ownerName;
    /** 乐观锁版本号：更新保存时原样回传，不匹配说明已被他人修改 */
    private int revision;
    /** authType=ak 时注入的请求头名称；空表示默认 X-Z-AK */
    private String authHeader;
    /** authType=ak 时的值模板：&lt;...&gt; 为调用时填入凭据的槽位 */
    private String authValueTemplate;
    /** 已发布后草稿与快照不一致，前端提示需再次发布 */
    private boolean hasUnpublishedChanges;
    private LocalDateTime updateTime;
    private LocalDateTime publishTime;
    /** 仅详情返回：草稿配置与发布快照（{baseUrl, tools:[...]}） */
    private Map<String, Object> draftConfig;
    private Map<String, Object> publishedConfig;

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

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getBaseUrl() {
        return baseUrl;
    }

    public void setBaseUrl(String baseUrl) {
        this.baseUrl = baseUrl;
    }

    public int getToolCount() {
        return toolCount;
    }

    public void setToolCount(int toolCount) {
        this.toolCount = toolCount;
    }

    public boolean isCookieConfigured() {
        return cookieConfigured;
    }

    public void setCookieConfigured(boolean cookieConfigured) {
        this.cookieConfigured = cookieConfigured;
    }

    public boolean isCredentialConfigured() {
        return credentialConfigured;
    }

    public void setCredentialConfigured(boolean credentialConfigured) {
        this.credentialConfigured = credentialConfigured;
    }

    public String getAuthType() {
        return authType;
    }

    public void setAuthType(String authType) {
        this.authType = authType;
    }

    public String getOwnerId() {
        return ownerId;
    }

    public void setOwnerId(String ownerId) {
        this.ownerId = ownerId;
    }

    public String getOwnerName() {
        return ownerName;
    }

    public void setOwnerName(String ownerName) {
        this.ownerName = ownerName;
    }

    public int getRevision() {
        return revision;
    }

    public void setRevision(int revision) {
        this.revision = revision;
    }

    public String getAuthHeader() {
        return authHeader;
    }

    public void setAuthHeader(String authHeader) {
        this.authHeader = authHeader;
    }

    public String getAuthValueTemplate() {
        return authValueTemplate;
    }

    public void setAuthValueTemplate(String authValueTemplate) {
        this.authValueTemplate = authValueTemplate;
    }

    public boolean isHasUnpublishedChanges() {
        return hasUnpublishedChanges;
    }

    public void setHasUnpublishedChanges(boolean hasUnpublishedChanges) {
        this.hasUnpublishedChanges = hasUnpublishedChanges;
    }

    public LocalDateTime getUpdateTime() {
        return updateTime;
    }

    public void setUpdateTime(LocalDateTime updateTime) {
        this.updateTime = updateTime;
    }

    public LocalDateTime getPublishTime() {
        return publishTime;
    }

    public void setPublishTime(LocalDateTime publishTime) {
        this.publishTime = publishTime;
    }

    public Map<String, Object> getDraftConfig() {
        return draftConfig;
    }

    public void setDraftConfig(Map<String, Object> draftConfig) {
        this.draftConfig = draftConfig;
    }

    public Map<String, Object> getPublishedConfig() {
        return publishedConfig;
    }

    public void setPublishedConfig(Map<String, Object> publishedConfig) {
        this.publishedConfig = publishedConfig;
    }
}
