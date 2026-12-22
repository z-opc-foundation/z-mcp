package com.zifang.z.mcp.core.servicehub.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * MCP 服务版本与操作流水：发布/回滚/保存/停用/启用/删除/复制/恢复各落一行。
 */
@TableName("mcp_service_version")
public class McpServiceVersionEntity {

    /** 发布动作 */
    public static final String ACTION_PUBLISH = "PUBLISH";
    /** 回滚动作 */
    public static final String ACTION_ROLLBACK = "ROLLBACK";
    /** 草稿保存 */
    public static final String ACTION_SAVE = "SAVE";
    /** 停用 */
    public static final String ACTION_DISABLE = "DISABLE";
    /** 启用 */
    public static final String ACTION_ENABLE = "ENABLE";
    /** 删除 */
    public static final String ACTION_DELETE = "DELETE";
    /** 复制（新建草稿副本） */
    public static final String ACTION_CLONE = "CLONE";
    /** 从回收站恢复 */
    public static final String ACTION_RESTORE = "RESTORE";

    /** 可作为回滚目标的动作：只有生效过的发布快照。 */
    public static boolean rollbackableAction(String action) {
        return ACTION_PUBLISH.equals(action) || ACTION_ROLLBACK.equals(action);
    }

    /** 自增主键 */
    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    /** 租户编码 */
    private String tenantCode;

    /** 服务业务编码 */
    private String serviceCode;

    /** 版本标识：快照内容 FNV-1a 指纹（8 位十六进制） */
    private String version;

    /** 服务内递增版本序号，列表展示 v12；存量行为空 */
    private Integer versionNo;

    /** PUBLISH 发布 / ROLLBACK 回滚 / SAVE 草稿保存 / DISABLE 停用 / ENABLE 启用 / DELETE 删除 / CLONE 复制 / RESTORE 恢复 */
    private String action;

    /** 变更备注，发布/回滚时可选填写 */
    private String remark;

    /** 操作时的配置快照 JSON，回滚时以此恢复生效配置 */
    private String configSnapshot;

    /** 快照内工具数，列表展示用 */
    private Integer toolCount;

    /** 操作人主体 ID */
    private String operatorId;

    /** 操作人展示名 */
    private String operatorName;

    /** 逻辑归档：0 在线 / 1 超过留存上限被归档 */
    private Integer isDeleted;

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

    public String getTenantCode() {
        return tenantCode;
    }

    public void setTenantCode(String tenantCode) {
        this.tenantCode = tenantCode;
    }

    public String getServiceCode() {
        return serviceCode;
    }

    public void setServiceCode(String serviceCode) {
        this.serviceCode = serviceCode;
    }

    public String getVersion() {
        return version;
    }

    public void setVersion(String version) {
        this.version = version;
    }

    public Integer getVersionNo() {
        return versionNo;
    }

    public void setVersionNo(Integer versionNo) {
        this.versionNo = versionNo;
    }

    public String getAction() {
        return action;
    }

    public void setAction(String action) {
        this.action = action;
    }

    public String getRemark() {
        return remark;
    }

    public void setRemark(String remark) {
        this.remark = remark;
    }

    public String getConfigSnapshot() {
        return configSnapshot;
    }

    public void setConfigSnapshot(String configSnapshot) {
        this.configSnapshot = configSnapshot;
    }

    public Integer getToolCount() {
        return toolCount;
    }

    public void setToolCount(Integer toolCount) {
        this.toolCount = toolCount;
    }

    public String getOperatorId() {
        return operatorId;
    }

    public void setOperatorId(String operatorId) {
        this.operatorId = operatorId;
    }

    public String getOperatorName() {
        return operatorName;
    }

    public void setOperatorName(String operatorName) {
        this.operatorName = operatorName;
    }

    public Integer getIsDeleted() {
        return isDeleted;
    }

    public void setIsDeleted(Integer isDeleted) {
        this.isDeleted = isDeleted;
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
