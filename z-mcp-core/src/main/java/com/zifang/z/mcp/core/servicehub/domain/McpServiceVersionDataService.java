package com.zifang.z.mcp.core.servicehub.domain;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.zifang.z.mcp.core.servicehub.ServiceHubProperties;
import com.zifang.z.mcp.core.servicehub.domain.mapper.McpServiceVersionMapper;

import java.util.List;

/**
 * MCP 服务版本与操作流水持久化；每条查询都显式携带租户与服务编码。
 * 在线列表只看 is_deleted=0；超出留存上限的旧流水逻辑归档（is_deleted=1），可查询/导出/回滚。
 */
public class McpServiceVersionDataService {

    /** 版本在线列表默认保留条数；超出部分逻辑归档，仍可通过归档查询与留存导出读取。 */
    public static final int DEFAULT_RETENTION_LIMIT = 100;

    private final McpServiceVersionMapper versions;
    private final ServiceHubProperties properties;

    public McpServiceVersionDataService(McpServiceVersionMapper versions,
                                        ServiceHubProperties properties) {
        this.versions = versions;
        this.properties = properties;
    }

    /** 在线版本留存条数：配置可调，非法值回退默认 100。 */
    public int retentionLimit() {
        int limit = properties == null ? 0 : properties.getVersionRetentionLimit();
        return limit > 0 ? limit : DEFAULT_RETENTION_LIMIT;
    }

    public void insert(McpServiceVersionEntity row) {
        if (row.getIsDeleted() == null) {
            row.setIsDeleted(0);
        }
        versions.insert(row);
    }

    /** 操作流水，新在前：版本序号为主序，ID 仅作同序号兜底。 */
    public List<McpServiceVersionEntity> list(String tenant, String serviceCode) {
        return versions.selectList(new LambdaQueryWrapper<McpServiceVersionEntity>()
                .eq(McpServiceVersionEntity::getTenantCode, tenant)
                .eq(McpServiceVersionEntity::getServiceCode, serviceCode)
                .eq(McpServiceVersionEntity::getIsDeleted, 0)
                .orderByDesc(McpServiceVersionEntity::getVersionNo)
                .orderByDesc(McpServiceVersionEntity::getCreateTime)
                .orderByDesc(McpServiceVersionEntity::getId)
                .last("LIMIT " + retentionLimit()));
    }

    /** 已归档版本，新在前：超出留存条数后被逻辑归档的旧流水。 */
    public List<McpServiceVersionEntity> listArchived(String tenant, String serviceCode) {
        return versions.selectList(new LambdaQueryWrapper<McpServiceVersionEntity>()
                .eq(McpServiceVersionEntity::getTenantCode, tenant)
                .eq(McpServiceVersionEntity::getServiceCode, serviceCode)
                .eq(McpServiceVersionEntity::getIsDeleted, 1)
                .orderByDesc(McpServiceVersionEntity::getVersionNo)
                .orderByDesc(McpServiceVersionEntity::getCreateTime)
                .orderByDesc(McpServiceVersionEntity::getId));
    }

    /** 回滚/对比目标版本（含归档行）；必须归属同一租户同一服务。 */
    public McpServiceVersionEntity byId(String tenant, String serviceCode, Long id) {
        return versions.selectOne(new LambdaQueryWrapper<McpServiceVersionEntity>()
                .eq(McpServiceVersionEntity::getTenantCode, tenant)
                .eq(McpServiceVersionEntity::getServiceCode, serviceCode)
                .eq(McpServiceVersionEntity::getId, id)
                .last("LIMIT 1"));
    }

    /** 下一个服务内版本序号；调用方已持有服务行锁，同服务流水串行写入。 */
    public int nextVersionNo(String tenant, String serviceCode) {
        McpServiceVersionEntity last = versions.selectOne(new LambdaQueryWrapper<McpServiceVersionEntity>()
                .select(McpServiceVersionEntity::getVersionNo)
                .eq(McpServiceVersionEntity::getTenantCode, tenant)
                .eq(McpServiceVersionEntity::getServiceCode, serviceCode)
                .isNotNull(McpServiceVersionEntity::getVersionNo)
                .orderByDesc(McpServiceVersionEntity::getVersionNo)
                .last("LIMIT 1"));
        return last == null || last.getVersionNo() == null ? 1 : last.getVersionNo() + 1;
    }

    /** 在线列表保留最近 retentionLimit 条，更早流水逻辑归档（is_deleted=1），不再物理丢弃。 */
    public void prune(String tenant, String serviceCode) {
        McpServiceVersionEntity tail = versions.selectOne(new LambdaQueryWrapper<McpServiceVersionEntity>()
                .select(McpServiceVersionEntity::getId, McpServiceVersionEntity::getVersionNo)
                .eq(McpServiceVersionEntity::getTenantCode, tenant)
                .eq(McpServiceVersionEntity::getServiceCode, serviceCode)
                .eq(McpServiceVersionEntity::getIsDeleted, 0)
                .orderByDesc(McpServiceVersionEntity::getVersionNo)
                .orderByDesc(McpServiceVersionEntity::getCreateTime)
                .orderByDesc(McpServiceVersionEntity::getId)
                .last("LIMIT 1 OFFSET " + retentionLimit()));
        if (tail == null) {
            return;
        }
        LambdaUpdateWrapper<McpServiceVersionEntity> update = new LambdaUpdateWrapper<McpServiceVersionEntity>()
                .eq(McpServiceVersionEntity::getTenantCode, tenant)
                .eq(McpServiceVersionEntity::getServiceCode, serviceCode)
                .eq(McpServiceVersionEntity::getIsDeleted, 0)
                .set(McpServiceVersionEntity::getIsDeleted, 1);
        if (tail.getVersionNo() == null) {
            update.isNull(McpServiceVersionEntity::getVersionNo)
                    .le(McpServiceVersionEntity::getId, tail.getId());
        } else {
            update.and(w -> w.lt(McpServiceVersionEntity::getVersionNo, tail.getVersionNo())
                    .or().isNull(McpServiceVersionEntity::getVersionNo)
                    .or().eq(McpServiceVersionEntity::getVersionNo, tail.getVersionNo())
                    .le(McpServiceVersionEntity::getId, tail.getId()));
        }
        versions.update(null, update);
    }
}
