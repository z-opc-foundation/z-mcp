package com.zifang.z.mcp.core.servicehub.service.info;

import java.util.List;
import java.util.Map;

/** 两个版本快照的差异；before=所选历史版本，after=当前线上（或 compareVersionId 指定的历史版本）。 */
public class VersionDiffInfo {

    private Long versionId;
    private Integer versionNo;
    private String version;
    private String remark;
    private String action;
    /** 对比目标版本元信息；afterVersionId 为空表示对比目标为当前线上发布快照。 */
    private Long afterVersionId;
    private Integer afterVersionNo;
    private String afterVersion;
    private String afterAction;
    private String baseUrlBefore;
    private String baseUrlAfter;
    private int toolCountBefore;
    private int toolCountAfter;
    private List<ToolDiff> tools;

    public Long getVersionId() {
        return versionId;
    }

    public void setVersionId(Long versionId) {
        this.versionId = versionId;
    }

    public Integer getVersionNo() {
        return versionNo;
    }

    public void setVersionNo(Integer versionNo) {
        this.versionNo = versionNo;
    }

    public String getVersion() {
        return version;
    }

    public void setVersion(String version) {
        this.version = version;
    }

    public String getRemark() {
        return remark;
    }

    public void setRemark(String remark) {
        this.remark = remark;
    }

    public String getAction() {
        return action;
    }

    public void setAction(String action) {
        this.action = action;
    }

    public Long getAfterVersionId() {
        return afterVersionId;
    }

    public void setAfterVersionId(Long afterVersionId) {
        this.afterVersionId = afterVersionId;
    }

    public Integer getAfterVersionNo() {
        return afterVersionNo;
    }

    public void setAfterVersionNo(Integer afterVersionNo) {
        this.afterVersionNo = afterVersionNo;
    }

    public String getAfterVersion() {
        return afterVersion;
    }

    public void setAfterVersion(String afterVersion) {
        this.afterVersion = afterVersion;
    }

    public String getAfterAction() {
        return afterAction;
    }

    public void setAfterAction(String afterAction) {
        this.afterAction = afterAction;
    }

    public String getBaseUrlBefore() {
        return baseUrlBefore;
    }

    public void setBaseUrlBefore(String baseUrlBefore) {
        this.baseUrlBefore = baseUrlBefore;
    }

    public String getBaseUrlAfter() {
        return baseUrlAfter;
    }

    public void setBaseUrlAfter(String baseUrlAfter) {
        this.baseUrlAfter = baseUrlAfter;
    }

    public int getToolCountBefore() {
        return toolCountBefore;
    }

    public void setToolCountBefore(int toolCountBefore) {
        this.toolCountBefore = toolCountBefore;
    }

    public int getToolCountAfter() {
        return toolCountAfter;
    }

    public void setToolCountAfter(int toolCountAfter) {
        this.toolCountAfter = toolCountAfter;
    }

    public List<ToolDiff> getTools() {
        return tools;
    }

    public void setTools(List<ToolDiff> tools) {
        this.tools = tools;
    }

    /** 单工具差异：change=ADDED 线上新增 / REMOVED 线上已移除 / CHANGED 定义变化 / SAME 无变化。 */
    public static class ToolDiff {
        private String name;
        private String change;
        private Map<String, Object> before;
        private Map<String, Object> after;

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }

        public String getChange() {
            return change;
        }

        public void setChange(String change) {
            this.change = change;
        }

        public Map<String, Object> getBefore() {
            return before;
        }

        public void setBefore(Map<String, Object> before) {
            this.before = before;
        }

        public Map<String, Object> getAfter() {
            return after;
        }

        public void setAfter(Map<String, Object> after) {
            this.after = after;
        }
    }
}
