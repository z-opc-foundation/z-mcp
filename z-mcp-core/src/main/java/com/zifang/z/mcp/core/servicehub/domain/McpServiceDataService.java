package com.zifang.z.mcp.core.servicehub.domain;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.zifang.z.mcp.core.servicehub.domain.mapper.McpServiceMapper;

import java.time.LocalDateTime;
import java.util.List;

import org.springframework.util.StringUtils;

/**
 * MCP 服务持久化；每条查询都显式携带租户，不接受外部 Wrapper。
 */
public class McpServiceDataService {

    private final McpServiceMapper services;

    public McpServiceDataService(McpServiceMapper services) {
        this.services = services;
    }

    /** 读服务；写事务锁行，串行化发布与配置覆盖。 */
    public McpServiceEntity byCode(String tenant, String code, boolean lock) {
        LambdaQueryWrapper<McpServiceEntity> query = new LambdaQueryWrapper<McpServiceEntity>()
                .eq(McpServiceEntity::getTenantCode, tenant).eq(McpServiceEntity::getCode, code);
        if (lock) {
            query.last("FOR UPDATE");
        }
        return services.selectOne(query);
    }

    public boolean codeExists(String tenant, String code) {
        return services.selectCount(new LambdaQueryWrapper<McpServiceEntity>()
                .eq(McpServiceEntity::getTenantCode, tenant).eq(McpServiceEntity::getCode, code)) > 0;
    }

    public List<McpServiceEntity> listAll(String tenant) {
        return services.selectList(new LambdaQueryWrapper<McpServiceEntity>()
                .eq(McpServiceEntity::getTenantCode, tenant)
                .orderByDesc(McpServiceEntity::getUpdateTime).orderByDesc(McpServiceEntity::getId));
    }

    /** 已发布服务（停用行的快照不再暴露），绑定层只消费 PUBLISHED。 */
    public List<McpServiceEntity> listPublished() {
        return services.selectList(new LambdaQueryWrapper<McpServiceEntity>()
                .eq(McpServiceEntity::getStatus, McpServiceEntity.STATUS_PUBLISHED)
                .orderByDesc(McpServiceEntity::getPublishTime).orderByDesc(McpServiceEntity::getId));
    }

    /** 分页清单；keyword 模糊匹配名称或编码，status 精确过滤。 */
    public Page<McpServiceEntity> page(String tenant, String keyword, String status,
                                       long current, long size) {
        LambdaQueryWrapper<McpServiceEntity> query = new LambdaQueryWrapper<McpServiceEntity>()
                .eq(McpServiceEntity::getTenantCode, tenant);
        if (StringUtils.hasText(keyword)) {
            query.and(w -> w.like(McpServiceEntity::getName, keyword)
                    .or().like(McpServiceEntity::getCode, keyword));
        }
        if (StringUtils.hasText(status)) {
            query.eq(McpServiceEntity::getStatus, status);
        }
        query.orderByDesc(McpServiceEntity::getUpdateTime).orderByDesc(McpServiceEntity::getId);
        return services.selectPage(new Page<McpServiceEntity>(current, size), query);
    }

    /** 保存服务，更新条件同时限定租户和业务码。 */
    public void save(McpServiceEntity row) {
        if (row.getId() == null) {
            services.insert(row);
        } else {
            services.update(row, new LambdaUpdateWrapper<McpServiceEntity>()
                    .eq(McpServiceEntity::getTenantCode, row.getTenantCode())
                    .eq(McpServiceEntity::getCode, row.getCode()));
        }
    }

    /** 状态翻转（发布/停用/启用），不动配置列（除非显式给快照）。 */
    public void changeStatus(String tenant, String code, String status, String publishedConfig,
                             LocalDateTime publishTime, String actor) {
        LambdaUpdateWrapper<McpServiceEntity> update = new LambdaUpdateWrapper<McpServiceEntity>()
                .eq(McpServiceEntity::getTenantCode, tenant).eq(McpServiceEntity::getCode, code)
                .set(McpServiceEntity::getStatus, status)
                .set(McpServiceEntity::getUpdateBy, actor)
                .set(McpServiceEntity::getUpdateTime, LocalDateTime.now());
        if (publishedConfig != null) {
            update.set(McpServiceEntity::getPublishedConfig, publishedConfig);
        }
        if (publishTime != null) {
            update.set(McpServiceEntity::getPublishTime, publishTime);
        }
        services.update(null, update);
    }
}
