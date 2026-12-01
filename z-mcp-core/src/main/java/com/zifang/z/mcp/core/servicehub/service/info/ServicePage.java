package com.zifang.z.mcp.core.servicehub.service.info;

import java.util.List;

/**
 * 分页清单（线形状 {records,total}；z-mcp-core 不依赖 z-util-core，
 * 控制器侧再投影成 z-util 的 PageResult）。
 */
public class ServicePage {

    private final List<ServiceInfo> records;
    private final long total;

    public ServicePage(List<ServiceInfo> records, long total) {
        this.records = records;
        this.total = total;
    }

    public List<ServiceInfo> getRecords() {
        return records;
    }

    public long getTotal() {
        return total;
    }
}
