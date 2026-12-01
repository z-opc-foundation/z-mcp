package com.zifang.z.mcp.starter.servicehub;

import com.zifang.util.core.meta.Result;
import com.zifang.z.mcp.core.servicehub.ServiceHubException;
import com.zifang.z.mcp.core.servicehub.service.McpServiceHubService;
import com.zifang.z.mcp.core.servicehub.service.info.DebugInfo;
import com.zifang.z.mcp.core.servicehub.service.info.ServiceInfo;
import com.zifang.z.mcp.core.servicehub.service.info.ServicePage;
import com.zifang.z.mcp.core.servicehub.service.param.ServiceSaveParam;
import com.zifang.util.core.meta.StatusCode;
import com.zifang.util.core.meta.page.PageResult;
import com.zifang.z.meta.api.annotation.BizApi;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * MCP 服务定义域 HTTP 协议适配（future-brain McpServiceController 的移植）。
 *
 * <p>前端契约定死的七个端点（网关前缀 /kapi 由网关剥掉，后端直接挂
 * {@code /api/mcp/v1/service/**}）；响应统一 {@code Result} 信封，前端拦截器按
 * {@code code==200 | success==true} 解包 data。租户/操作人没有登录态体系，
 * 从 {@code X-Tenant-Code}（缺省 default）与 {@code X-User-Id}（缺省 system）头读。
 */
@RestController
public class McpServiceController {

    static final String DEFAULT_TENANT = "default";
    static final String DEFAULT_ACTOR = "system";

    private final McpServiceHubService service;

    public McpServiceController(McpServiceHubService service) {
        this.service = service;
    }

    /** 服务分页清单：{current,size,keyword,status} → {records,total}。 */
    @PostMapping("/api/mcp/v1/service/page")
    @BizApi(summary = "MCP 服务分页", description = "MCP 服务分页清单（卡片字段，不带配置体）", tags = {"z-mcp"})
    public Result<PageResult<ServiceInfo>> page(@RequestBody(required = false) PageQueryRequest request,
                                                @RequestHeader(value = "X-Tenant-Code", required = false) String tenant) {
        long current = request == null || request.getCurrent() == null ? 1L : request.getCurrent();
        long size = request == null || request.getSize() == null ? 20L : request.getSize();
        ServicePage page = service.page(current, size,
                request == null ? null : request.getKeyword(),
                request == null ? null : request.getStatus(),
                tenantOf(tenant));
        PageResult<ServiceInfo> result = new PageResult<ServiceInfo>(
                page.getRecords(), page.getTotal(), current, size);
        return Result.success(result);
    }

    /** 服务详情（含草稿与发布快照）。 */
    @PostMapping("/api/mcp/v1/service/detail")
    @BizApi(summary = "MCP 服务详情", description = "MCP 服务详情（含草稿与发布快照）", tags = {"z-mcp"})
    public Result<ServiceInfo> detail(@RequestBody CodeRequest request,
                                      @RequestHeader(value = "X-Tenant-Code", required = false) String tenant) {
        return Result.success(service.detail(request.getCode(), tenantOf(tenant)));
    }

    /** 保存草稿：create=true 新建、false 更新。 */
    @PostMapping("/api/mcp/v1/service/save")
    @BizApi(summary = "保存 MCP 服务", description = "保存草稿：create=true 新建、false 更新", tags = {"z-mcp"})
    public Result<ServiceInfo> save(@RequestBody SaveRequest request,
                                    @RequestHeader(value = "X-Tenant-Code", required = false) String tenant,
                                    @RequestHeader(value = "X-User-Id", required = false) String actor) {
        return Result.success(service.save(toParam(request), request.isCreate(),
                tenantOf(tenant), actorOf(actor)));
    }

    /** 发布：草稿快照为生效配置，并把工具挂进注册表。 */
    @PostMapping("/api/mcp/v1/service/publish")
    @BizApi(summary = "发布 MCP 服务", description = "发布：草稿快照为生效配置", tags = {"z-mcp"})
    public Result<ServiceInfo> publish(@RequestBody CodeRequest request,
                                       @RequestHeader(value = "X-Tenant-Code", required = false) String tenant,
                                       @RequestHeader(value = "X-User-Id", required = false) String actor) {
        return Result.success(service.publish(request.getCode(), tenantOf(tenant), actorOf(actor)));
    }

    /** 停用：工具从 tools/list 消失，配置保留。 */
    @PostMapping("/api/mcp/v1/service/disable")
    @BizApi(summary = "停用 MCP 服务", description = "停用 MCP 服务", tags = {"z-mcp"})
    public Result<Boolean> disable(@RequestBody CodeRequest request,
                                   @RequestHeader(value = "X-Tenant-Code", required = false) String tenant,
                                   @RequestHeader(value = "X-User-Id", required = false) String actor) {
        service.disable(request.getCode(), tenantOf(tenant), actorOf(actor));
        return Result.success(Boolean.TRUE);
    }

    /** 启用：恢复到最近发布快照。 */
    @PostMapping("/api/mcp/v1/service/enable")
    @BizApi(summary = "启用 MCP 服务", description = "启用 MCP 服务", tags = {"z-mcp"})
    public Result<Boolean> enable(@RequestBody CodeRequest request,
                                  @RequestHeader(value = "X-Tenant-Code", required = false) String tenant,
                                  @RequestHeader(value = "X-User-Id", required = false) String actor) {
        service.enable(request.getCode(), tenantOf(tenant), actorOf(actor));
        return Result.success(Boolean.TRUE);
    }

    /** 在线调试：对草稿用真实参数试调上游。 */
    @PostMapping("/api/mcp/v1/service/debug")
    @BizApi(summary = "在线调试工具", description = "在线调试工具：对草稿配置用真实参数试调上游", tags = {"z-mcp"})
    public Result<DebugInfo> debug(@RequestBody DebugRequest request,
                                   @RequestHeader(value = "X-Tenant-Code", required = false) String tenant) {
        return Result.success(service.debug(request.getCode(), request.getToolName(),
                request.getArguments(), tenantOf(tenant)));
    }

    // -------------------------------------------------------------- 错误映射

    /** 业务失败：54xxx 号段错误码 + 中文文案进 Result 信封。 */
    @ExceptionHandler(ServiceHubException.class)
    public Result<Void> handleServiceHub(ServiceHubException e) {
        final String message = e.getMessage();
        StatusCode status = new StatusCode() {
            @Override public int getCode() {
                return e.getCode();
            }

            @Override public String getMessage() {
                return message;
            }
        };
        return Result.error(status);
    }

    /** 兜底失败：参数绑定/JSON 解析等基础设施错误，不带内部细节。 */
    @ExceptionHandler(Exception.class)
    public Result<Void> handleGeneric(Exception e) {
        return Result.fail("MCP 服务操作失败：" + e.getMessage());
    }

    // -------------------------------------------------------------- 请求体

    private static ServiceSaveParam toParam(SaveRequest request) {
        ServiceSaveParam param = new ServiceSaveParam();
        param.setCode(request.getCode());
        param.setName(request.getName());
        param.setDescription(request.getDescription());
        param.setBaseUrl(request.getBaseUrl());
        param.setCookie(request.getCookie());
        List<ServiceSaveParam.ToolParam> tools = new ArrayList<ServiceSaveParam.ToolParam>();
        if (request.getTools() != null) {
            for (ToolItem item : request.getTools()) {
                ServiceSaveParam.ToolParam tool = new ServiceSaveParam.ToolParam();
                tool.setName(item.getName());
                tool.setDescription(item.getDescription());
                tool.setSchema(item.getSchema());
                tool.setMethod(item.getMethod());
                tool.setPath(item.getPath());
                tool.setQuery(item.getQuery());
                tool.setHeaders(item.getHeaders());
                tool.setBody(item.getBody());
                tools.add(tool);
            }
        }
        param.setTools(tools);
        return param;
    }

    private static String tenantOf(String tenant) {
        return tenant == null || tenant.trim().isEmpty() ? DEFAULT_TENANT : tenant.trim();
    }

    private static String actorOf(String actor) {
        return actor == null || actor.trim().isEmpty() ? DEFAULT_ACTOR : actor.trim();
    }

    /** 分页查询。 */
    public static class PageQueryRequest {
        private Long current = 1L;
        private Long size = 20L;
        private String keyword;
        private String status;

        public Long getCurrent() {
            return current;
        }

        public void setCurrent(Long current) {
            this.current = current;
        }

        public Long getSize() {
            return size;
        }

        public void setSize(Long size) {
            this.size = size;
        }

        public String getKeyword() {
            return keyword;
        }

        public void setKeyword(String keyword) {
            this.keyword = keyword;
        }

        public String getStatus() {
            return status;
        }

        public void setStatus(String status) {
            this.status = status;
        }
    }

    /** 按业务编码定位服务。 */
    public static class CodeRequest {
        private String code;

        public String getCode() {
            return code;
        }

        public void setCode(String code) {
            this.code = code;
        }
    }

    /** 保存服务草稿；create=true 新建、false 更新。 */
    public static class SaveRequest {
        private String code;
        private String name;
        private String description;
        private String baseUrl;
        /** 上游 Cookie 明文；空表示保持原值 */
        private String cookie;
        private boolean create;
        private List<ToolItem> tools;

        public String getCode() {
            return code;
        }

        public void setCode(String code) {
            this.code = code;
        }

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }

        public String getDescription() {
            return description;
        }

        public void setDescription(String description) {
            this.description = description;
        }

        public String getBaseUrl() {
            return baseUrl;
        }

        public void setBaseUrl(String baseUrl) {
            this.baseUrl = baseUrl;
        }

        public String getCookie() {
            return cookie;
        }

        public void setCookie(String cookie) {
            this.cookie = cookie;
        }

        public boolean isCreate() {
            return create;
        }

        public void setCreate(boolean create) {
            this.create = create;
        }

        public List<ToolItem> getTools() {
            return tools;
        }

        public void setTools(List<ToolItem> tools) {
            this.tools = tools;
        }
    }

    /** 单工具定义：参数 Schema 与 HTTP 请求模板（schema/query/headers 收原始 Map，
     *  body 任意 JSON，形态交给校验器裁决而不是绑定器提前拒绝）。 */
    public static class ToolItem {
        private String name;
        private String description;
        private Map<String, Object> schema;
        private String method;
        private String path;
        private Map<String, Object> query;
        private Map<String, Object> headers;
        private Object body;

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }

        public String getDescription() {
            return description;
        }

        public void setDescription(String description) {
            this.description = description;
        }

        public Map<String, Object> getSchema() {
            return schema;
        }

        public void setSchema(Map<String, Object> schema) {
            this.schema = schema;
        }

        public String getMethod() {
            return method;
        }

        public void setMethod(String method) {
            this.method = method;
        }

        public String getPath() {
            return path;
        }

        public void setPath(String path) {
            this.path = path;
        }

        public Map<String, Object> getQuery() {
            return query;
        }

        public void setQuery(Map<String, Object> query) {
            this.query = query;
        }

        public Map<String, Object> getHeaders() {
            return headers;
        }

        public void setHeaders(Map<String, Object> headers) {
            this.headers = headers;
        }

        public Object getBody() {
            return body;
        }

        public void setBody(Object body) {
            this.body = body;
        }
    }

    /** 在线调试。 */
    public static class DebugRequest {
        private String code;
        private String toolName;
        private Map<String, Object> arguments;

        public String getCode() {
            return code;
        }

        public void setCode(String code) {
            this.code = code;
        }

        public String getToolName() {
            return toolName;
        }

        public void setToolName(String toolName) {
            this.toolName = toolName;
        }

        public Map<String, Object> getArguments() {
            return arguments;
        }

        public void setArguments(Map<String, Object> arguments) {
            this.arguments = arguments;
        }
    }
}
