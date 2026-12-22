package com.zifang.z.mcp.core.servicehub.service.info;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/** 版本留存导出：在线版本与已归档旧版本的完整流水和配置快照（凭据明文不入快照）。 */
public class ServiceVersionExport {

    private String serviceCode;
    private String serviceName;
    private int retentionLimit;
    private int activeCount;
    private int archivedCount;
    private LocalDateTime exportedAt;
    private List<VersionItem> versions;

    public String getServiceCode() {
        return serviceCode;
    }

    public void setServiceCode(String serviceCode) {
        this.serviceCode = serviceCode;
    }

    public String getServiceName() {
        return serviceName;
    }

    public void setServiceName(String serviceName) {
        this.serviceName = serviceName;
    }

    public int getRetentionLimit() {
        return retentionLimit;
    }

    public void setRetentionLimit(int retentionLimit) {
        this.retentionLimit = retentionLimit;
    }

    public int getActiveCount() {
        return activeCount;
    }

    public void setActiveCount(int activeCount) {
        this.activeCount = activeCount;
    }

    public int getArchivedCount() {
        return archivedCount;
    }

    public void setArchivedCount(int archivedCount) {
        this.archivedCount = archivedCount;
    }

    public LocalDateTime getExportedAt() {
        return exportedAt;
    }

    public void setExportedAt(LocalDateTime exportedAt) {
        this.exportedAt = exportedAt;
    }

    public List<VersionItem> getVersions() {
        return versions;
    }

    public void setVersions(List<VersionItem> versions) {
        this.versions = versions;
    }

    /** 导出版本流水项：保留原字段名称，额外带归档标记与完整配置快照。 */
    public static class VersionItem {
        private Long id;
        private String version;
        private Integer versionNo;
        private String action;
        private String remark;
        private int toolCount;
        private String operator;
        private LocalDateTime publishTime;
        private boolean current;
        private boolean rollbackable;
        private boolean archived;
        private Map<String, Object> configSnapshot;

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

        public boolean isArchived() {
            return archived;
        }

        public void setArchived(boolean archived) {
            this.archived = archived;
        }

        public Map<String, Object> getConfigSnapshot() {
            return configSnapshot;
        }

        public void setConfigSnapshot(Map<String, Object> configSnapshot) {
            this.configSnapshot = configSnapshot;
        }
    }
}
