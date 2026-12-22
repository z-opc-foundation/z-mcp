package com.zifang.z.mcp.core.servicehub.service.info;

import java.time.LocalDateTime;

/** 版本与操作流水视图；content 快照不对外返回。 */
public class ServiceVersionInfo {

    /** 流水行 ID；存量发布（早于版本表）合成的行没有 ID，不可回滚。 */
    private Long id;
    /** 快照内容指纹（8 位十六进制），机器核对用 */
    private String version;
    /** 服务内递增版本序号（v12 便于人工引用）；存量行为空 */
    private Integer versionNo;
    /** PUBLISH 发布 / ROLLBACK 回滚 / SAVE 草稿保存 / DISABLE 停用 / ENABLE 启用 / DELETE 删除 / CLONE 复制 / RESTORE 恢复 */
    private String action;
    /** 变更备注，发布/回滚时可选填写 */
    private String remark;
    private int toolCount;
    private String operator;
    private LocalDateTime publishTime;
    /** 是否为当前线上生效版本（最新一条 PUBLISH/ROLLBACK） */
    private boolean current;
    /** 是否可作为回滚目标：发布/回滚快照且非当前版本 */
    private boolean rollbackable;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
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

    public int getToolCount() {
        return toolCount;
    }

    public void setToolCount(int toolCount) {
        this.toolCount = toolCount;
    }

    public String getOperator() {
        return operator;
    }

    public void setOperator(String operator) {
        this.operator = operator;
    }

    public LocalDateTime getPublishTime() {
        return publishTime;
    }

    public void setPublishTime(LocalDateTime publishTime) {
        this.publishTime = publishTime;
    }

    public boolean isCurrent() {
        return current;
    }

    public void setCurrent(boolean current) {
        this.current = current;
    }

    public boolean isRollbackable() {
        return rollbackable;
    }

    public void setRollbackable(boolean rollbackable) {
        this.rollbackable = rollbackable;
    }
}
