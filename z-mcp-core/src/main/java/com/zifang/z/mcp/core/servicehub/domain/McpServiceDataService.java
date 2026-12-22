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
 * 逻辑删除列 is_deleted 未配 @TableLogic，各查询显式过滤（0 正常 / 1 回收站）。
 */
public class McpServiceDataService {

    private final McpServiceMapper services;

    public McpServiceDataService(McpServiceMapper services) {
        this.services = services;
    }

    /** 读服务（未删除）；写事务锁行，串行化发布与配置覆盖。 */
    public McpServiceEntity byCode(String tenant, String code, boolean lock) {
        LambdaQueryWrapper<McpServiceEntity> query = new LambdaQueryWrapper<McpServiceEntity>()
                .eq(McpServiceEntity::getTenantCode, tenant).eq(McpServiceEntity::getCode, code)
                .eq(McpServiceEntity::getIsDeleted, 0);
        if (lock) {
            query.last("FOR UPDATE");
        }
        return services.selectOne(query);
    }

    public boolean codeExists(String tenant, String code) {
        return services.selectCount(new LambdaQueryWrapper<McpServiceEntity>()
                .eq(McpServiceEntity::getTenantCode, tenant).eq(McpServiceEntity::getCode, code)
                .eq(McpServiceEntity::getIsDeleted, 0)) > 0;
    }

    /** 编码占用（含回收站中的逻辑删除行，唯一键含 deleted 行）：新建/复制/恢复判定用。 */
    public boolean codeOccupied(String tenant, String code) {
        return services.selectCount(new LambdaQueryWrapper<McpServiceEntity>()
                .eq(McpServiceEntity::getTenantCode, tenant).eq(McpServiceEntity::getCode, code)) > 0;
    }

    public List<McpServiceEntity> listAll(String tenant) {
        return services.selectList(new LambdaQueryWrapper<McpServiceEntity>()
                .eq(McpServiceEntity::getTenantCode, tenant)
                .eq(McpServiceEntity::getIsDeleted, 0)
                .orderByDesc(McpServiceEntity::getUpdateTime).orderByDesc(McpServiceEntity::getId));
    }

    /**
     * 全租户服务行：工具暴露名全局唯一，保存/发布/启用的跨租户查重要扫全量。
     * 只取查重所需列，不读凭据与说明。
     */
    public List<McpServiceEntity> listAllAcrossTenants() {
        return services.selectList(new LambdaQueryWrapper<McpServiceEntity>()
                .select(McpServiceEntity::getTenantCode, McpServiceEntity::getCode,
                        McpServiceEntity::getDraftConfig, McpServiceEntity::getPublishedConfig)
                .eq(McpServiceEntity::getIsDeleted, 0));
    }

    /** 已发布服务（停用行的快照不再暴露），绑定层只消费 PUBLISHED；按 id 升序保证多实例绑定一致。 */
    public List<McpServiceEntity> listPublished() {
        return services.selectList(new LambdaQueryWrapper<McpServiceEntity>()
                .eq(McpServiceEntity::getStatus, McpServiceEntity.STATUS_PUBLISHED)
                .eq(McpServiceEntity::getIsDeleted, 0)
                .orderByAsc(McpServiceEntity::getId));
    }

    /** 当前租户的已发布服务，供用户侧连接市场出料。 */
    public List<McpServiceEntity> listPublishedByTenant(String tenant) {
        return services.selectList(new LambdaQueryWrapper<McpServiceEntity>()
                .eq(McpServiceEntity::getTenantCode, tenant)
                .eq(McpServiceEntity::getStatus, McpServiceEntity.STATUS_PUBLISHED)
                .eq(McpServiceEntity::getIsDeleted, 0)
                .orderByDesc(McpServiceEntity::getPublishTime).orderByDesc(McpServiceEntity::getId));
    }

    /**
     * 分页清单；owner 非空时只返回该操作人名下的服务。归属口径与连接市场一致：
     * create_by 为本人，或存量行缺 create_by 时按最后操作人认定。
     */
    public Page<McpServiceEntity> page(String tenant, String keyword, String status, String owner,
                                       long current, long size) {
        LambdaQueryWrapper<McpServiceEntity> query = new LambdaQueryWrapper<McpServiceEntity>()
                .eq(McpServiceEntity::getTenantCode, tenant)
                .eq(McpServiceEntity::getIsDeleted, 0);
        if (StringUtils.hasText(owner)) {
            query.and(w -> w.eq(McpServiceEntity::getCreateBy, owner)
                    .or(sub -> sub.isNull(McpServiceEntity::getCreateBy)
                            .eq(McpServiceEntity::getUpdateBy, owner)));
        }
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

    /** 回收站清单：逻辑删除行，owner 口径与分页清单一致；按删除时间（update_time）倒序。 */
    public List<McpServiceEntity> listDeleted(String tenant, String owner) {
        LambdaQueryWrapper<McpServiceEntity> query = new LambdaQueryWrapper<McpServiceEntity>()
                .eq(McpServiceEntity::getTenantCode, tenant)
                .eq(McpServiceEntity::getIsDeleted, 1);
        if (StringUtils.hasText(owner)) {
            query.and(w -> w.eq(McpServiceEntity::getCreateBy, owner)
                    .or(sub -> sub.isNull(McpServiceEntity::getCreateBy)
                            .eq(McpServiceEntity::getUpdateBy, owner)));
        }
        query.orderByDesc(McpServiceEntity::getUpdateTime).orderByDesc(McpServiceEntity::getId);
        return services.selectList(query);
    }

    /** 按编码定位回收站行；lock=true 时 FOR UPDATE 串行化恢复。 */
    public McpServiceEntity findDeletedByCode(String tenant, String code, boolean lock) {
        LambdaQueryWrapper<McpServiceEntity> query = new LambdaQueryWrapper<McpServiceEntity>()
                .eq(McpServiceEntity::getTenantCode, tenant).eq(McpServiceEntity::getCode, code)
                .eq(McpServiceEntity::getIsDeleted, 1);
        if (lock) {
            query.last("FOR UPDATE");
        }
        return services.selectOne(query);
    }

    /** 从回收站恢复：清逻辑删除标记并推进 revision，使删除期间的在途编辑失效。 */
    public boolean restore(String tenant, String code, String actor) {
        return services.update(null, new LambdaUpdateWrapper<McpServiceEntity>()
                .eq(McpServiceEntity::getTenantCode, tenant).eq(McpServiceEntity::getCode, code)
                .eq(McpServiceEntity::getIsDeleted, 1)
                .set(McpServiceEntity::getIsDeleted, 0)
                .set(McpServiceEntity::getUpdateBy, actor)
                .set(McpServiceEntity::getUpdateTime, LocalDateTime.now())
                .setSql("revision = revision + 1")) > 0;
    }

    /**
     * 保存服务：insert 或按租户+业务码更新。expectedRevision 非空时条件更新，
     * 返回 false 表示版本号已被他人推进；每次更新自增 revision。
     */
    public boolean save(McpServiceEntity row, Integer expectedRevision) {
        if (row.getId() == null) {
            row.setRevision(0);
            row.setIsDeleted(0);
            services.insert(row);
            return true;
        }
        LambdaUpdateWrapper<McpServiceEntity> update = new LambdaUpdateWrapper<McpServiceEntity>()
                .eq(McpServiceEntity::getTenantCode, row.getTenantCode())
                .eq(McpServiceEntity::getCode, row.getCode())
                .eq(McpServiceEntity::getIsDeleted, 0)
                .setSql("revision = revision + 1");
        if (expectedRevision != null) {
            update.eq(McpServiceEntity::getRevision, expectedRevision);
        }
        // revision 走 setSql 自增，实体上先清空避免被整体写回旧值；
        // is_deleted 是 NOT NULL 列且带 updateStrategy=IGNORED，不能置空（否则被整体
        // 写回 SET is_deleted = NULL 触发约束错误）；活动行 entity 上恒为 0，原样写回安全。
        row.setRevision(null);
        return services.update(row, update) > 0;
    }

    /** 状态翻转（发布/停用/启用），不动配置列（除非显式给快照）；revision 自增供并发保存方感知。 */
    public void changeStatus(String tenant, String code, String status, String publishedConfig,
                             LocalDateTime publishTime, String actor) {
        LambdaUpdateWrapper<McpServiceEntity> update = new LambdaUpdateWrapper<McpServiceEntity>()
                .eq(McpServiceEntity::getTenantCode, tenant).eq(McpServiceEntity::getCode, code)
                .eq(McpServiceEntity::getIsDeleted, 0)
                .set(McpServiceEntity::getStatus, status)
                .set(McpServiceEntity::getUpdateBy, actor)
                .set(McpServiceEntity::getUpdateTime, LocalDateTime.now())
                .setSql("revision = revision + 1");
        if (publishedConfig != null) {
            update.set(McpServiceEntity::getPublishedConfig, publishedConfig);
        }
        if (publishTime != null) {
            update.set(McpServiceEntity::getPublishTime, publishTime);
        }
        services.update(null, update);
    }

    /** 逻辑删除；revision 自增使在途编辑立即失效。 */
    public boolean softDelete(String tenant, String code, String actor) {
        return services.update(null, new LambdaUpdateWrapper<McpServiceEntity>()
                .eq(McpServiceEntity::getTenantCode, tenant).eq(McpServiceEntity::getCode, code)
                .eq(McpServiceEntity::getIsDeleted, 0)
                .set(McpServiceEntity::getIsDeleted, 1)
                .set(McpServiceEntity::getUpdateBy, actor)
                .set(McpServiceEntity::getUpdateTime, LocalDateTime.now())
                .setSql("revision = revision + 1")) > 0;
    }

    /** 回滚：快照同时写回草稿与发布快照，状态不动；revision 自增。 */
    public void resetToSnapshot(String tenant, String code, String config, LocalDateTime publishTime,
                                String actor) {
        services.update(null, new LambdaUpdateWrapper<McpServiceEntity>()
                .eq(McpServiceEntity::getTenantCode, tenant).eq(McpServiceEntity::getCode, code)
                .eq(McpServiceEntity::getIsDeleted, 0)
                .set(McpServiceEntity::getDraftConfig, config)
                .set(McpServiceEntity::getPublishedConfig, config)
                .set(McpServiceEntity::getPublishTime, publishTime)
                .set(McpServiceEntity::getUpdateBy, actor)
                .set(McpServiceEntity::getUpdateTime, LocalDateTime.now())
                .setSql("revision = revision + 1"));
    }
}
