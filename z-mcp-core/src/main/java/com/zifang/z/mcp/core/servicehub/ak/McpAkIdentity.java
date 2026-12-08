package com.zifang.z.mcp.core.servicehub.ak;

/**
 * 已验证的 AK 归属快照（future-brain AkIdentity 的移植）；没有密钥字段，
 * 不改变调用人的业务权限上下文。签发时定格，校验时原样还原。
 */
public final class McpAkIdentity {

    private final String akId;
    private final String tenantCode;
    private final String akName;
    private final String akMasked;
    private final String ownerType;
    private final String ownerId;
    private final String ownerName;

    public McpAkIdentity(String akId, String tenantCode, String akName, String akMasked,
                         String ownerType, String ownerId, String ownerName) {
        this.akId = akId;
        this.tenantCode = tenantCode;
        this.akName = akName;
        this.akMasked = akMasked;
        this.ownerType = ownerType;
        this.ownerId = ownerId;
        this.ownerName = ownerName;
    }

    public String getAkId() {
        return akId;
    }

    public String getTenantCode() {
        return tenantCode;
    }

    public String getAkName() {
        return akName;
    }

    public String getAkMasked() {
        return akMasked;
    }

    public String getOwnerType() {
        return ownerType;
    }

    public String getOwnerId() {
        return ownerId;
    }

    public String getOwnerName() {
        return ownerName;
    }
}
