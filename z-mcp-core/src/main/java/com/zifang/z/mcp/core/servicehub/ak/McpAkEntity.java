package com.zifang.z.mcp.core.servicehub.ak;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * 接入 AK（future-brain sys_ak 的移植）：MCP 客户端门面的调用方身份凭据。
 *
 * <p>对齐 sys_ak 语义：ak_code 即凭据明文（固定前缀+随机串，签发时只回一次），
 * 行上定格归属主体快照（tenant/ownerType/ownerId/ownerName），校验时原样还原。
 * FB 的资源范围行（sys_ak_scope）本波不搬：z-mcp 的可见面由租户与工具注册天然收敛，
 * 范围治理留给 z-cognition/z-agent-kernel 波次接 AK 审批体系时再加。
 */
@TableName("mcp_ak")
public class McpAkEntity {

    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    /** AK 凭据明文（ak_z_ + 随机串）；全局唯一，即请求头/Bearer 里的值 */
    private String akCode;

    /** 展示名 */
    private String akName;

    /** 启用状态：1 启用 / 0 停用；存量 NULL 视为停用 */
    private Integer enable;

    /** 归属租户编码（签发时定格） */
    private String tenantCode;

    /** 归属类型：PERSONAL / APPLICATION */
    private String ownerType;

    /** 归属主体 id（X-User-Id，签发时定格） */
    private String ownerId;

    /** 归属主体名（签发时定格） */
    private String ownerName;

    /** 说明 */
    private String description;

    private LocalDateTime createTime;
    private LocalDateTime updateTime;
    private String createBy;
    private String updateBy;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getAkCode() {
        return akCode;
    }

    public void setAkCode(String akCode) {
        this.akCode = akCode;
    }

    public String getAkName() {
        return akName;
    }

    public void setAkName(String akName) {
        this.akName = akName;
    }

    public Integer getEnable() {
        return enable;
    }

    public void setEnable(Integer enable) {
        this.enable = enable;
    }

    public String getTenantCode() {
        return tenantCode;
    }

    public void setTenantCode(String tenantCode) {
        this.tenantCode = tenantCode;
    }

    public String getOwnerType() {
        return ownerType;
    }

    public void setOwnerType(String ownerType) {
        this.ownerType = ownerType;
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

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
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
