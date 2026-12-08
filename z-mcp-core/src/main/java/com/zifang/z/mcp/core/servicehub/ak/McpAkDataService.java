package com.zifang.z.mcp.core.servicehub.ak;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.zifang.z.mcp.core.servicehub.domain.mapper.McpAkMapper;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 接入 AK 持久化；每条查询都显式携带租户或按全局唯一 ak_code 精确查，不接受外部 Wrapper。
 */
public class McpAkDataService {

    private final McpAkMapper aks;

    public McpAkDataService(McpAkMapper aks) {
        this.aks = aks;
    }

    /** 按凭据明文全局查（AK 是租户唯一信任源，反查不限定租户）。 */
    public McpAkEntity byCode(String akCode) {
        if (!StringUtils.hasText(akCode)) {
            return null;
        }
        return aks.selectOne(new LambdaQueryWrapper<McpAkEntity>()
                .eq(McpAkEntity::getAkCode, akCode.trim()));
    }

    /** 按主键查（管理与本人试调用）。 */
    public McpAkEntity byId(long id) {
        return aks.selectById(id);
    }

    /** 租户内 AK 清单。 */
    public List<McpAkEntity> list(String tenant) {
        return aks.selectList(new LambdaQueryWrapper<McpAkEntity>()
                .eq(McpAkEntity::getTenantCode, tenant)
                .orderByDesc(McpAkEntity::getId));
    }

    public void insert(McpAkEntity row) {
        aks.insert(row);
    }

    /** 启停：只动 enable 与审计列，不动凭据。 */
    public void changeEnable(long id, boolean enable, String actor) {
        aks.update(null, new LambdaUpdateWrapper<McpAkEntity>()
                .eq(McpAkEntity::getId, id)
                .set(McpAkEntity::getEnable, enable ? 1 : 0)
                .set(McpAkEntity::getUpdateBy, actor)
                .set(McpAkEntity::getUpdateTime, LocalDateTime.now()));
    }
}
