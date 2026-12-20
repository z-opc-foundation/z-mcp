package com.zifang.z.mcp.core.servicehub.ak;

import com.zifang.z.mcp.core.servicehub.ServiceHubException;
import com.zifang.util.core.lang.StringUtil;
import com.zifang.z.mcp.core.servicehub.ServiceHubStatusCode;
import org.springframework.util.StringUtils;

import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 接入 AK 服务（future-brain AkService 的对位物）：签发、启停、按凭据还原归属快照、
 * 本人凭据揭示。AK 是门面的租户唯一信任源：校验只认 mcp_ak 行上定格的绑定关系，
 * 请求头与请求体里的任何租户表达都不参与裁决。
 *
 * <p>ak_code 即凭据明文（FB sys_ak 同语义）：只在这里与请求头中出现，
 * 不进日志与异常文案；查询类返回一律脱敏。
 */
public class McpAkService {

    private final McpAkDataService data;
    private final SecureRandom random = new SecureRandom();

    public McpAkService(McpAkDataService data) {
        this.data = data;
    }

    /** 签发结果：akCode 为完整明文，只在本次返回，之后一律脱敏。 */
    public static final class Issued {
        private final McpAkEntity row;
        private final String akCode;

        Issued(McpAkEntity row, String akCode) {
            this.row = row;
            this.akCode = akCode;
        }

        public McpAkEntity getRow() {
            return row;
        }

        public String getAkCode() {
            return akCode;
        }
    }

    /**
     * 签发一把归属当前用户的 AK：归属快照（租户/类型/主体）在签发时定格。
     */
    public Issued issue(String tenant, String name, String ownerType, String ownerId,
                        String ownerName, String description, String actor) {
        if (!StringUtils.hasText(tenant) || !StringUtils.hasText(ownerId)) {
            throw new ServiceHubException(ServiceHubStatusCode.PARAM_INVALID);
        }
        String type = StringUtils.hasText(ownerType) ? ownerType.trim()
                : McpAkConstants.OWNER_PERSONAL;
        if (!McpAkConstants.OWNER_PERSONAL.equals(type)
                && !McpAkConstants.OWNER_APPLICATION.equals(type)) {
            throw new ServiceHubException(ServiceHubStatusCode.PARAM_INVALID);
        }
        String code = McpAkConstants.PREFIX + randomToken();
        McpAkEntity row = new McpAkEntity();
        row.setAkCode(code);
        row.setAkName(StringUtils.hasText(name) ? name.trim() : "AK");
        row.setEnable(1);
        row.setTenantCode(tenant);
        row.setOwnerType(type);
        row.setOwnerId(ownerId.trim());
        row.setOwnerName(StringUtil.trimToEmpty(ownerName));
        row.setDescription(StringUtil.trimToEmpty(description));
        row.setCreateTime(LocalDateTime.now());
        row.setUpdateTime(LocalDateTime.now());
        row.setCreateBy(actor);
        row.setUpdateBy(actor);
        data.insert(row);
        return new Issued(row, code);
    }

    /** 启停 AK；只允许归属本人（与试调同一归属纪律）。 */
    public void changeEnable(long akId, boolean enable, String tenant, String ownerId, String actor) {
        McpAkEntity row = requireOwn(akId, tenant, ownerId);
        data.changeEnable(row.getId(), enable, actor);
    }

    /**
     * 按凭据明文校验并还原归属快照；不存在或停用一律报 AK_NOT_FOUND，
     * 不区分两种情形，不泄露存在性。
     */
    public McpAkIdentity verifyIdentity(String akCode) {
        McpAkEntity row = data.byCode(akCode);
        if (row == null || row.getEnable() == null || row.getEnable() != 1
                || !StringUtils.hasText(row.getTenantCode())
                || !StringUtils.hasText(row.getOwnerId())) {
            throw new ServiceHubException(ServiceHubStatusCode.AK_NOT_FOUND);
        }
        return new McpAkIdentity(String.valueOf(row.getId()), row.getTenantCode(), row.getAkName(),
                masked(row.getAkCode()), row.getOwnerType(), row.getOwnerId(), row.getOwnerName());
    }

    /**
     * 本人 AK 揭示：租户+主体+主键三重匹配才回明文；非本人与查无统一报
     * AK_NOT_FOUND，不泄露存在性（FB revealAkCode 同语义）。
     * 返回值只进内存与请求头，不进任何返回对象与日志。
     */
    public String revealAkCode(String tenant, long akId, String ownerId) {
        if (!StringUtils.hasText(ownerId)) {
            throw new ServiceHubException(ServiceHubStatusCode.AK_NOT_FOUND);
        }
        McpAkEntity row = data.byId(akId);
        if (row == null || row.getEnable() == null || row.getEnable() != 1
                || !StringUtils.hasText(row.getAkCode())
                || !ownerId.trim().equals(row.getOwnerId())
                || (tenant != null && !tenant.trim().equals(row.getTenantCode()))) {
            throw new ServiceHubException(ServiceHubStatusCode.AK_NOT_FOUND);
        }
        return row.getAkCode();
    }

    /** 租户内清单（本人视角：只回自己的 AK，脱敏）。 */
    public List<McpAkEntity> listMine(String tenant, String ownerId) {
        List<McpAkEntity> out = new ArrayList<McpAkEntity>();
        if (!StringUtils.hasText(ownerId)) {
            return out;
        }
        for (McpAkEntity row : data.list(tenant)) {
            if (ownerId.trim().equals(row.getOwnerId())) {
                out.add(row);
            }
        }
        return out;
    }

    private McpAkEntity requireOwn(long akId, String tenant, String ownerId) {
        if (!StringUtils.hasText(ownerId)) {
            throw new ServiceHubException(ServiceHubStatusCode.AK_NOT_FOUND);
        }
        McpAkEntity row = data.byId(akId);
        if (row == null || !ownerId.trim().equals(row.getOwnerId())
                || (tenant != null && !tenant.trim().equals(row.getTenantCode()))) {
            throw new ServiceHubException(ServiceHubStatusCode.AK_NOT_FOUND);
        }
        return row;
    }

    /** 行上凭据的脱敏形态（对外视图用），明文不出本类与请求头。 */
    public String maskedOf(McpAkEntity row) {
        return row == null ? null : masked(row.getAkCode());
    }

    /** 脱敏展示：ak_z_abcd****（保留前缀与前 4 位随机串）。 */
    private static String masked(String akCode) {
        if (akCode == null || akCode.length() <= McpAkConstants.PREFIX.length() + 4) {
            return akCode;
        }
        return akCode.substring(0, McpAkConstants.PREFIX.length() + 4) + "****";
    }

    private String randomToken() {
        byte[] bytes = new byte[12];
        random.nextBytes(bytes);
        StringBuilder out = new StringBuilder(16);
        String alphabet = "0123456789abcdefghjkmnpqrstuvwxyzABCDEFGHJKMNPQRSTUVWXYZ";
        for (byte b : bytes) {
            out.append(alphabet.charAt((b & 0xFF) % alphabet.length()));
        }
        return out.toString();
    }
}
