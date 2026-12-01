package com.zifang.z.mcp.core.servicehub.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * MCP 代理服务（服务定义域）：发布后作为 MCP 工具集挂进本机注册表。
 *
 * <p>租户列保留（tenant_code，缺省 {@code default}，由控制器从 {@code X-Tenant-Code}
 * 头读），但没有 FB 那套租户/AK 范围体系——列在，语义只是数据隔离位。
 */
@TableName("mcp_service")
public class McpServiceEntity {

    /** 草稿态 */
    public static final String STATUS_DRAFT = "DRAFT";

    /** 已发布 */
    public static final String STATUS_PUBLISHED = "PUBLISHED";

    /** 停用 */
    public static final String STATUS_DISABLED = "DISABLED";

    /** 数据库自增主键 */
    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    /** 租户编码（缺省 default） */
    private String tenantCode;

    /** 服务业务编码；租户内唯一 */
    private String code;

    /** 服务名称 */
    private String name;

    /** 服务说明 */
    private String description;

    /** DRAFT 草稿 / PUBLISHED 已发布 / DISABLED 停用 */
    private String status;

    /** 草稿配置 JSON：{baseUrl, tools:[{name,description,schema,method,path,query,headers,body}]} */
    private String draftConfig;

    /** 发布快照 JSON，消费者工具面以此为准 */
    private String publishedConfig;

    /** 最近一次发布时间 */
    private LocalDateTime publishTime;

    /** 上游 Cookie 密文（AES-256-GCM），读接口不回显 */
    private String cookieCipher;

    /** GCM 随机 IV Base64 */
    private String cookieIv;

    /** 加密密钥版本 */
    private String cookieKeyVersion;

    /** 创建时间 */
    private LocalDateTime createTime;

    /** 更新时间 */
    private LocalDateTime updateTime;

    /** 创建人（X-User-Id，缺省 system） */
    private String createBy;

    /** 更新人（X-User-Id，缺省 system） */
    private String updateBy;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getTenantCode() {
        return tenantCode;
    }

    public void setTenantCode(String tenantCode) {
        this.tenantCode = tenantCode;
    }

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

    public String getDraftConfig() {
        return draftConfig;
    }

    public void setDraftConfig(String draftConfig) {
        this.draftConfig = draftConfig;
    }

    public String getPublishedConfig() {
        return publishedConfig;
    }

    public void setPublishedConfig(String publishedConfig) {
        this.publishedConfig = publishedConfig;
    }

    public LocalDateTime getPublishTime() {
        return publishTime;
    }

    public void setPublishTime(LocalDateTime publishTime) {
        this.publishTime = publishTime;
    }

    public String getCookieCipher() {
        return cookieCipher;
    }

    public void setCookieCipher(String cookieCipher) {
        this.cookieCipher = cookieCipher;
    }

    public String getCookieIv() {
        return cookieIv;
    }

    public void setCookieIv(String cookieIv) {
        this.cookieIv = cookieIv;
    }

    public String getCookieKeyVersion() {
        return cookieKeyVersion;
    }

    public void setCookieKeyVersion(String cookieKeyVersion) {
        this.cookieKeyVersion = cookieKeyVersion;
    }

    public LocalDateTime getCreateTime() {
        return createTime;
    }

    public void setCreateTime(LocalDateTime createTime) {
        this.createTime = createTime;
    }

    public LocalDateTime getUpdateTime() {
        return updateTime;
    }

    public void setUpdateTime(LocalDateTime updateTime) {
        this.updateTime = updateTime;
    }

    public String getCreateBy() {
        return createBy;
    }

    public void setCreateBy(String createBy) {
        this.createBy = createBy;
    }

    public String getUpdateBy() {
        return updateBy;
    }

    public void setUpdateBy(String updateBy) {
        this.updateBy = updateBy;
    }
}
