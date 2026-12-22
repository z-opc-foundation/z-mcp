package com.zifang.z.mcp.core.servicehub.service;

import com.zifang.z.mcp.core.json.Wire;
import com.zifang.z.mcp.core.registry.McpRegistry;
import com.zifang.z.mcp.core.servicehub.ServiceHubCaller;
import com.zifang.z.mcp.core.servicehub.domain.McpServiceDataService;
import com.zifang.z.mcp.core.servicehub.domain.McpServiceEntity;
import com.zifang.z.mcp.core.servicehub.service.info.McpMarketServiceInfo;
import com.zifang.z.mcp.core.servicehub.service.info.McpMarketToolInfo;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 用户侧连接市场：出料当前租户已发布服务，只投影工具名、说明与入参结构，
 * 上游地址、Cookie、请求模板一律不出核心域。平台内置工具组（注解声明 code 的
 * 提供方，如记忆库、知识库）排在已发布代理服务之前。
 */
public class McpMarketService {

    private final McpServiceDataService data;
    private final McpRegistry registry;

    public McpMarketService(McpServiceDataService data, McpRegistry registry) {
        this.data = data;
        this.registry = registry;
    }

    /** 已发布服务清单；keyword 命中名称、编码或说明。 */
    public List<McpMarketServiceInfo> list(String keyword, ServiceHubCaller caller) {
        String kw = StringUtils.hasText(keyword) ? keyword.trim().toLowerCase() : null;
        String me = caller.getActorId();
        String tenant = caller.getTenant();
        List<McpMarketServiceInfo> result = new ArrayList<McpMarketServiceInfo>();
        for (McpRegistry.ProviderGroup group : registry.listProviderGroups()) {
            McpMarketServiceInfo info = toInfo(group);
            if (kw != null && !matches(info, kw)) {
                continue;
            }
            result.add(info);
        }
        for (McpServiceEntity row : data.listPublishedByTenant(tenant)) {
            McpMarketServiceInfo info = toInfo(row, me);
            if (kw != null && !matches(info, kw)) {
                continue;
            }
            result.add(info);
        }
        return result;
    }

    private boolean matches(McpMarketServiceInfo info, String kw) {
        return contains(info.getName(), kw) || contains(info.getCode(), kw)
                || contains(info.getDescription(), kw);
    }

    private boolean contains(String value, String kw) {
        return value != null && value.toLowerCase().contains(kw);
    }

    private McpMarketServiceInfo toInfo(McpServiceEntity row, String me) {
        McpMarketServiceInfo info = new McpMarketServiceInfo();
        info.setCode(row.getCode());
        info.setName(row.getName());
        info.setDescription(row.getDescription());
        info.setPublishTime(row.getPublishTime());
        // 存量行缺少 create_by（早期保存未回填），按最后操作人认定归属
        info.setCreatedByMe(me != null && (me.equals(row.getCreateBy())
                || (row.getCreateBy() == null && me.equals(row.getUpdateBy()))));
        List<McpMarketToolInfo> tools = new ArrayList<McpMarketToolInfo>();
        Map<String, Object> config = parse(row.getPublishedConfig());
        if (config != null) {
            Object toolsNode = config.get("tools");
            if (toolsNode instanceof List) {
                for (Object item : (List<?>) toolsNode) {
                    if (item instanceof Map) {
                        tools.add(toTool((Map<?, ?>) item));
                    }
                }
            }
        }
        info.setTools(tools);
        info.setToolCount(tools.size());
        return info;
    }

    /** 内置工具组投影：无发布时间、无人归属，所有有效 AK 可调用。 */
    private McpMarketServiceInfo toInfo(McpRegistry.ProviderGroup group) {
        McpMarketServiceInfo info = new McpMarketServiceInfo();
        info.setCode(group.getCode());
        info.setName(group.getName());
        info.setDescription(group.getDescription());
        info.setBuiltin(true);
        List<McpMarketToolInfo> tools = new ArrayList<McpMarketToolInfo>();
        for (McpRegistry.ToolEntry tool : registry.providerGroupEntries(group)) {
            McpMarketToolInfo item = new McpMarketToolInfo();
            item.setName(tool.name);
            item.setDescription(tool.description);
            item.setSchema(parseSchema(tool.schemaJson));
            tools.add(item);
        }
        info.setTools(tools);
        info.setToolCount(tools.size());
        return info;
    }

    private McpMarketToolInfo toTool(Map<?, ?> tool) {
        McpMarketToolInfo item = new McpMarketToolInfo();
        item.setName(text(tool.get("name")));
        item.setDescription(text(tool.get("description")));
        Object schema = tool.get("schema");
        item.setSchema(schema instanceof Map ? castMap(schema) : null);
        return item;
    }

    private Map<String, Object> parseSchema(String schemaJson) {
        if (!StringUtils.hasText(schemaJson)) {
            return null;
        }
        return Wire.toMap(Wire.read(schemaJson));
    }

    private Map<String, Object> parse(String config) {
        if (!StringUtils.hasText(config)) {
            return null;
        }
        return Wire.toMap(Wire.read(config));
    }

    private static String text(Object value) {
        return value instanceof String ? (String) value : null;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> castMap(Object node) {
        return (Map<String, Object>) node;
    }
}
