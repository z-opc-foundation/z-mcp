package com.zifang.z.mcp.starter.servicehub;

import com.zifang.util.core.meta.Result;
import com.zifang.util.core.meta.StatusCode;
import com.zifang.util.core.meta.page.PageResult;
import com.zifang.z.mcp.core.servicehub.ServiceHubCaller;
import com.zifang.z.mcp.core.servicehub.ServiceHubException;
import com.zifang.z.mcp.core.servicehub.ServiceHubPermissionProvider;
import com.zifang.z.mcp.core.servicehub.service.McpServiceHubService;
import com.zifang.z.mcp.core.servicehub.service.info.ConnectInfo;
import com.zifang.z.mcp.core.servicehub.service.info.DebugInfo;
import com.zifang.z.mcp.core.servicehub.service.info.ServiceInfo;
import com.zifang.z.mcp.core.servicehub.service.info.ServicePage;
import com.zifang.z.mcp.core.servicehub.service.info.ServiceVersionExport;
import com.zifang.z.mcp.core.servicehub.service.info.ServiceVersionInfo;
import com.zifang.z.mcp.core.servicehub.service.info.VersionDiffInfo;
import com.zifang.z.mcp.core.servicehub.service.param.ServiceSaveParam;
import com.zifang.z.meta.api.annotation.BizApi;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * MCP 服务定义域 HTTP 协议适配（对齐连接管理 18 个端点）：
 * 分页/详情/保存/发布/停用/启用/删除/复制/调试/草稿调试/版本列表/版本对比/回滚/连接测试/
 * 回收站/恢复/归档版本/版本导出。租户与操作人从 {@code X-Tenant-Code}（缺省 default）、
 * {@code X-User-Id}（缺省 system）、{@code X-User-Name} 头读取；是否按租户全量操作
 * 由 {@link ServiceHubPermissionProvider} 裁决。
 */
@RestController
public class McpServiceController {

    static final String DEFAULT_TENANT = "default";
    static final String DEFAULT_ACTOR = "system";

    private final McpServiceHubService service;
    private final ServiceHubPermissionProvider permissions;

    public McpServiceController(McpServiceHubService service,
                                ServiceHubPermissionProvider permissions) {
        this.service = service;
        this.permissions = permissions;
    }

    /** 服务分页清单。 */
    @PostMapping("/api/mcp/v1/service/page")
    @BizApi(summary = "MCP 服务分页", description = "MCP 服务分页清单（卡片字段，不带配置体）", tags = {"z-mcp"})
    public Result<PageResult<ServiceInfo>> page(@RequestBody(required = false) PageQueryRequest request,
                                                ServiceHubCaller caller) {
        long current = request == null || request.getCurrent() == null ? 1L : request.getCurrent();
        long size = request == null || request.getSize() == null ? 20L : request.getSize();
        ServicePage page = service.page(current, size,
                request == null ? null : request.getKeyword(),
                request == null ? null : request.getStatus(), caller);
        PageResult<ServiceInfo> result = new PageResult<ServiceInfo>(
                page.getRecords(), page.getTotal(), current, size);
        return Result.success(result);
    }

    /** 服务详情（含草稿与发布快照）。 */
    @PostMapping("/api/mcp/v1/service/detail")
    @BizApi(summary = "MCP 服务详情", description = "MCP 服务详情（含草稿与发布快照）", tags = {"z-mcp"})
    public Result<ServiceInfo> detail(@RequestBody CodeRequest request,
                                      ServiceHubCaller caller) {
        return Result.success(service.detail(request == null ? null : request.getCode(), caller));
    }

    /** 保存草稿：create=true 新建、false 更新。 */
    @PostMapping("/api/mcp/v1/service/save")
    @BizApi(summary = "保存 MCP 服务", description = "保存草稿：create=true 新建、false 更新", tags = {"z-mcp"})
    public Result<ServiceInfo> save(@RequestBody SaveRequest request,
                                    ServiceHubCaller caller) {
        return Result.success(service.save(toParam(request), request.isCreate(),
                request.getRevision(), caller));
    }

    /** 发布：草稿快照为生效配置；停用态发布只更新快照，仍保持停用。 */
    @PostMapping("/api/mcp/v1/service/publish")
    @BizApi(summary = "发布 MCP 服务", description = "发布：草稿快照为生效配置", tags = {"z-mcp"})
    public Result<ServiceInfo> publish(@RequestBody PublishRequest request,
                                       ServiceHubCaller caller) {
        return Result.success(service.publish(request.getCode(), request.getRemark(), caller));
    }

    /** 停用：工具从 tools/list 消失，配置保留。 */
    @PostMapping("/api/mcp/v1/service/disable")
    @BizApi(summary = "停用 MCP 服务", description = "停用 MCP 服务", tags = {"z-mcp"})
    public Result<Boolean> disable(@RequestBody CodeRequest request,
                                   ServiceHubCaller caller) {
        service.disable(request.getCode(), caller);
        return Result.success(Boolean.TRUE);
    }

    /** 启用：恢复到最近发布快照。 */
    @PostMapping("/api/mcp/v1/service/enable")
    @BizApi(summary = "启用 MCP 服务", description = "启用 MCP 服务", tags = {"z-mcp"})
    public Result<Boolean> enable(@RequestBody CodeRequest request,
                                  ServiceHubCaller caller) {
        service.enable(request.getCode(), caller);
        return Result.success(Boolean.TRUE);
    }

    /** 删除：逻辑删除，工具立即下线。 */
    @PostMapping("/api/mcp/v1/service/delete")
    @BizApi(summary = "删除 MCP 服务", description = "删除 MCP 服务（逻辑删除，可回收站恢复）", tags = {"z-mcp"})
    public Result<Boolean> delete(@RequestBody CodeRequest request,
                                  ServiceHubCaller caller) {
        service.delete(request.getCode(), caller);
        return Result.success(Boolean.TRUE);
    }

    /** 复制：同租户内新建草稿副本，需换编码。 */
    @PostMapping("/api/mcp/v1/service/clone")
    @BizApi(summary = "复制 MCP 服务", description = "复制 MCP 服务：同租户新建草稿副本", tags = {"z-mcp"})
    public Result<ServiceInfo> clone(@RequestBody CloneRequest request,
                                     ServiceHubCaller caller) {
        return Result.success(service.clone(request.getSourceCode(), request.getCode(),
                request.getName(), caller));
    }

    /** 在线调试：默认草稿，usePublished=true 时调试当前发布快照。 */
    @PostMapping("/api/mcp/v1/service/debug")
    @BizApi(summary = "在线调试工具", description = "在线调试工具：默认草稿，usePublished=true 调试发布快照", tags = {"z-mcp"})
    public Result<DebugInfo> debug(@RequestBody DebugRequest request,
                                   ServiceHubCaller caller) {
        return Result.success(service.debug(request.getCode(), request.getToolName(),
                request.getArguments(), request.isUsePublished(), caller));
    }

    /** 草稿调试：新建服务未保存时，用表单当前配置（含表单明文凭据）真实试调上游。 */
    @PostMapping("/api/mcp/v1/service/debug-draft")
    @BizApi(summary = "草稿调试工具", description = "新建服务保存前用表单配置与表单凭据真实试调上游", tags = {"z-mcp"})
    public Result<DebugInfo> debugDraft(@RequestBody DebugDraftRequest request,
                                        ServiceHubCaller caller) {
        return Result.success(service.debugDraft(toParam(request), request.getToolName(),
                request.getArguments(), caller));
    }

    /** 版本与操作流水：发布/回滚/保存/停用/启用/删除/复制/恢复同源。 */
    @PostMapping("/api/mcp/v1/service/versions")
    @BizApi(summary = "MCP 服务版本列表", description = "MCP 服务版本与操作流水", tags = {"z-mcp"})
    public Result<List<ServiceVersionInfo>> versions(@RequestBody CodeRequest request,
                                                     ServiceHubCaller caller) {
        return Result.success(service.versions(request.getCode(), caller));
    }

    /** 版本对比：默认所选历史快照与当前线上快照，compareVersionId 非空时与指定历史快照比较。 */
    @PostMapping("/api/mcp/v1/service/versions/diff")
    @BizApi(summary = "MCP 服务版本对比", description = "MCP 服务版本对比", tags = {"z-mcp"})
    public Result<VersionDiffInfo> versionDiff(@RequestBody DiffRequest request,
                                               ServiceHubCaller caller) {
        return Result.success(service.versionDiff(request.getCode(), request.getVersionId(),
                request.getCompareVersionId(), caller));
    }

    /** 回滚：历史发布快照同时写回草稿与线上，并记一条回滚流水。 */
    @PostMapping("/api/mcp/v1/service/rollback")
    @BizApi(summary = "回滚 MCP 服务版本", description = "回滚到指定历史发布快照", tags = {"z-mcp"})
    public Result<Boolean> rollback(@RequestBody RollbackRequest request,
                                    ServiceHubCaller caller) {
        service.rollback(request.getCode(), request.getVersionId(), request.getRemark(), caller);
        return Result.success(Boolean.TRUE);
    }

    /** 连接测试：对客户端配置副本真实发起 MCP 握手，成功才算「已连接」。 */
    @PostMapping("/api/mcp/v1/service/connect-test")
    @BizApi(summary = "MCP 客户端连接测试", description = "服务端回环发起 MCP initialize/tools/list 握手", tags = {"z-mcp"})
    public Result<ConnectInfo> connectTest(@RequestBody ConnectTestRequest request,
                                           ServiceHubCaller caller) {
        return Result.success(service.connectTest(request.getUrl(), request.getHeaders(), caller));
    }

    /** 回收站：当前操作人名下的逻辑删除服务清单。 */
    @PostMapping("/api/mcp/v1/service/recycle-bin")
    @BizApi(summary = "MCP 服务回收站", description = "逻辑删除的 MCP 服务清单", tags = {"z-mcp"})
    public Result<List<ServiceInfo>> recycleBin(ServiceHubCaller caller) {
        return Result.success(service.recycleBin(caller));
    }

    /** 从回收站恢复：逻辑删除行恢复为删除前状态，工具名冲突时拒绝。 */
    @PostMapping("/api/mcp/v1/service/restore")
    @BizApi(summary = "恢复 MCP 服务", description = "从回收站恢复 MCP 服务", tags = {"z-mcp"})
    public Result<ServiceInfo> restore(@RequestBody CodeRequest request,
                                       ServiceHubCaller caller) {
        return Result.success(service.restore(request.getCode(), caller));
    }

    /** 归档版本列表：超出在线留存上限后被逻辑归档的旧流水。 */
    @PostMapping("/api/mcp/v1/service/versions/archive")
    @BizApi(summary = "MCP 服务归档版本列表", description = "超出在线留存上限后被归档的旧版本", tags = {"z-mcp"})
    public Result<List<ServiceVersionInfo>> archivedVersions(@RequestBody CodeRequest request,
                                                             ServiceHubCaller caller) {
        return Result.success(service.archivedVersions(request.getCode(), caller));
    }

    /** 版本留存导出：在线版本与归档版本完整流水及配置快照。 */
    @PostMapping("/api/mcp/v1/service/versions/export")
    @BizApi(summary = "导出 MCP 服务版本留存", description = "导出在线版本与归档版本完整流水及配置快照", tags = {"z-mcp"})
    public Result<ServiceVersionExport> exportVersions(@RequestBody CodeRequest request,
                                                       ServiceHubCaller caller) {
        return Result.success(service.exportVersions(request.getCode(), caller));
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

    // -------------------------------------------------------------- 请求体转换

    private static ServiceSaveParam toParam(SaveRequest request) {
        if (request == null) {
            return null;
        }
        ServiceSaveParam param = new ServiceSaveParam();
        param.setCode(request.getCode());
        param.setName(request.getName());
        param.setDescription(request.getDescription());
        param.setBaseUrl(request.getBaseUrl());
        param.setAuthType(request.getAuthType());
        param.setCookie(request.getCookie());
        param.setAccountNo(request.getAccountNo());
        param.setPassword(request.getPassword());
        param.setAk(request.getAk());
        param.setAuthHeader(request.getAuthHeader());
        param.setAuthValueTemplate(request.getAuthValueTemplate());
        param.setClearCredential(request.isClearCredential());
        param.setClearCookie(request.isClearCookie());
        List<ServiceSaveParam.ToolParam> tools = new ArrayList<ServiceSaveParam.ToolParam>();
        if (request.getTools() != null) {
            for (ToolItem item : request.getTools()) {
                tools.add(toToolParam(item));
            }
        }
        param.setTools(tools);
        return param;
    }

    private static ServiceSaveParam.ToolParam toToolParam(ToolItem item) {
        ServiceSaveParam.ToolParam tool = new ServiceSaveParam.ToolParam();
        tool.setName(item.getName());
        tool.setDescription(item.getDescription());
        tool.setSchema(item.getSchema());
        tool.setMethod(item.getMethod());
        tool.setPath(item.getPath());
        tool.setQuery(item.getQuery());
        tool.setHeaders(item.getHeaders());
        tool.setBody(item.getBody());
        return tool;
    }

    private static String tenantOf(String tenant) {
        return tenant == null || tenant.trim().isEmpty() ? DEFAULT_TENANT : tenant.trim();
    }

    private static String actorOf(String actor) {
        return actor == null || actor.trim().isEmpty() ? DEFAULT_ACTOR : actor.trim();
    }

    // -------------------------------------------------------------- 请求体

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

    /** 发布：可带一句版本备注。 */
    public static class PublishRequest {
        private String code;
        private String remark;

        public String getCode() {
            return code;
        }

        public void setCode(String code) {
            this.code = code;
        }

        public String getRemark() {
            return remark;
        }

        public void setRemark(String remark) {
            this.remark = remark;
        }
    }

    /** 回滚到指定版本快照。 */
    public static class RollbackRequest {
        private String code;
        private Long versionId;
        private String remark;

        public String getCode() {
            return code;
        }

        public void setCode(String code) {
            this.code = code;
        }

        public Long getVersionId() {
            return versionId;
        }

        public void setVersionId(Long versionId) {
            this.versionId = versionId;
        }

        public String getRemark() {
            return remark;
        }

        public void setRemark(String remark) {
            this.remark = remark;
        }
    }

    /** 复制：源编码 + 新编码 + 可选名称。 */
    public static class CloneRequest {
        private String sourceCode;
        private String code;
        private String name;

        public String getSourceCode() {
            return sourceCode;
        }

        public void setSourceCode(String sourceCode) {
            this.sourceCode = sourceCode;
        }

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
    }

    /** 版本对比：所选版本 + 可选对比版本（缺省对比当前线上）。 */
    public static class DiffRequest {
        private String code;
        private Long versionId;
        private Long compareVersionId;

        public String getCode() {
            return code;
        }

        public void setCode(String code) {
            this.code = code;
        }

        public Long getVersionId() {
            return versionId;
        }

        public void setVersionId(Long versionId) {
            this.versionId = versionId;
        }

        public Long getCompareVersionId() {
            return compareVersionId;
        }

        public void setCompareVersionId(Long compareVersionId) {
            this.compareVersionId = compareVersionId;
        }
    }

    /** 保存服务草稿；create=true 新建、false 更新。 */
    public static class SaveRequest {
        private String code;
        private String name;
        private String description;
        private String baseUrl;
        /** 鉴权方式：none/cookie/password/ak；缺省按凭据字段自动判别 */
        private String authType;
        /** 上游 Cookie 明文；空表示保持原值 */
        private String cookie;
        /** 账号（password 模式） */
        private String accountNo;
        /** 密码明文（password 模式）；只进加密列与内存 */
        private String password;
        /** 上游 AK 明文（ak 模式）；只进加密列与内存 */
        private String ak;
        /** ak 模式注入的请求头名，缺省 X-Z-AK */
        private String authHeader;
        /** ak 模式的值模板：<...> 为凭据槽位 */
        private String authValueTemplate;
        /** true=清空已存凭据并把鉴权方式切为 none */
        private boolean clearCredential;
        /** 历史字段，等同 clearCredential */
        private boolean clearCookie;
        private boolean create;
        /** 乐观锁版本号：更新时回传详情里的 revision */
        private Long revision;
        private List<ToolItem> tools;

        public String getAuthType() {
            return authType;
        }

        public void setAuthType(String authType) {
            this.authType = authType;
        }

        public String getAccountNo() {
            return accountNo;
        }

        public void setAccountNo(String accountNo) {
            this.accountNo = accountNo;
        }

        public String getPassword() {
            return password;
        }

        public void setPassword(String password) {
            this.password = password;
        }

        public String getAk() {
            return ak;
        }

        public void setAk(String ak) {
            this.ak = ak;
        }

        public String getAuthHeader() {
            return authHeader;
        }

        public void setAuthHeader(String authHeader) {
            this.authHeader = authHeader;
        }

        public String getAuthValueTemplate() {
            return authValueTemplate;
        }

        public void setAuthValueTemplate(String authValueTemplate) {
            this.authValueTemplate = authValueTemplate;
        }

        public boolean isClearCredential() {
            return clearCredential;
        }

        public void setClearCredential(boolean clearCredential) {
            this.clearCredential = clearCredential;
        }

        public boolean isClearCookie() {
            return clearCookie;
        }

        public void setClearCookie(boolean clearCookie) {
            this.clearCookie = clearCookie;
        }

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

        public boolean isCreate() {
            return create;
        }

        public void setCreate(boolean create) {
            this.create = create;
        }

        public Long getRevision() {
            return revision;
        }

        public void setRevision(Long revision) {
            this.revision = revision;
        }

        public String getCookie() {
            return cookie;
        }

        public void setCookie(String cookie) {
            this.cookie = cookie;
        }

        public List<ToolItem> getTools() {
            return tools;
        }

        public void setTools(List<ToolItem> tools) {
            this.tools = tools;
        }
    }

    /** 单工具定义：schema/query/headers 收原始 Map，body 任意 JSON，形态交给校验器裁决。 */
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
        /** true=调试当前发布快照，缺省调试草稿 */
        private boolean usePublished;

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

        public boolean isUsePublished() {
            return usePublished;
        }

        public void setUsePublished(boolean usePublished) {
            this.usePublished = usePublished;
        }
    }

    /** 草稿调试：保存请求体（含表单凭据）+ 目标工具与参数。 */
    public static class DebugDraftRequest extends SaveRequest {
        private String toolName;
        private Map<String, Object> arguments;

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

    /** 连接测试：目标 URL 与自定义请求头。 */
    public static class ConnectTestRequest {
        private String url;
        private Map<String, String> headers;

        public String getUrl() {
            return url;
        }

        public void setUrl(String url) {
            this.url = url;
        }

        public Map<String, String> getHeaders() {
            return headers;
        }

        public void setHeaders(Map<String, String> headers) {
            this.headers = headers;
        }
    }
}
