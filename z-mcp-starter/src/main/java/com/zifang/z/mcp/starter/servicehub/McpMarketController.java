package com.zifang.z.mcp.starter.servicehub;

import com.zifang.util.core.meta.Result;
import com.zifang.z.mcp.core.servicehub.ServiceHubCaller;
import com.zifang.z.mcp.core.servicehub.ServiceHubException;
import com.zifang.z.mcp.core.servicehub.ServiceHubStatusCode;
import com.zifang.z.mcp.core.servicehub.service.McpMarketService;
import com.zifang.z.mcp.core.servicehub.service.McpTryCallService;
import com.zifang.z.mcp.core.servicehub.service.info.DebugInfo;
import com.zifang.z.mcp.core.servicehub.service.info.McpMarketServiceInfo;
import com.zifang.z.meta.api.annotation.BizApi;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 用户侧连接市场：已发布服务 + 内置工具组的投影清单与本人 AK 试调。
 * 配置管理走 {@link McpServiceController}；市场面不暴露上游地址与凭据。
 */
@RestController
public class McpMarketController {

    private final McpMarketService service;
    private final McpTryCallService tryCallService;

    public McpMarketController(McpMarketService service, McpTryCallService tryCallService) {
        this.service = service;
        this.tryCallService = tryCallService;
    }

    /** 已发布服务清单，面向普通用户的安全投影。 */
    @PostMapping("/api/mcp/v1/market/list")
    @BizApi(summary = "连接市场服务清单", description = "当前租户已发布 MCP 服务与平台内置工具组投影", tags = {"z-mcp"})
    public Result<List<McpMarketServiceInfo>> list(
            @RequestBody(required = false) MarketQueryRequest request,
            ServiceHubCaller caller) {
        return Result.success(service.list(request == null ? null : request.getKeyword(), caller));
    }

    /** 在线试调：以本人 AK 身份向本进程 MCP 客户端门面真实发起一次 tools/call。 */
    @PostMapping("/api/mcp/v1/market/try-call")
    @BizApi(summary = "在线试调", description = "用本人 AK 向 MCP 客户端门面真实试调一次工具", tags = {"z-mcp"})
    public Result<DebugInfo> tryCall(@RequestBody TryCallRequest request,
                                     HttpServletRequest servlet,
                                     ServiceHubCaller caller) {
        String endpoint = "http://127.0.0.1:" + servlet.getLocalPort()
                + McpClientController.CLIENT_PATH;
        long akId = parseAkId(request == null ? null : request.getAkId());
        return Result.success(tryCallService.tryCall(caller.getTenant(), caller.getActorId(),
                akId, request == null ? null : request.getToolName(),
                request == null ? null : request.getArguments(), endpoint));
    }

    private static long parseAkId(String akId) {
        if (akId == null || akId.trim().isEmpty()) {
            return -1L;
        }
        try {
            return Long.parseLong(akId.trim());
        } catch (NumberFormatException e) {
            return -1L;
        }
    }

    /** 业务失败映射：与 McpServiceController 同款 Result 信封。 */
    @ExceptionHandler(ServiceHubException.class)
    public Result<Void> handleServiceHub(ServiceHubException e) {
        final String message = e.getMessage();
        com.zifang.util.core.meta.StatusCode status = new com.zifang.util.core.meta.StatusCode() {
            @Override public int getCode() {
                return e.getCode();
            }

            @Override public String getMessage() {
                return message;
            }
        };
        return Result.error(status);
    }

    /** 连接市场查询。 */
    public static class MarketQueryRequest {
        private String keyword;

        public String getKeyword() {
            return keyword;
        }

        public void setKeyword(String keyword) {
            this.keyword = keyword;
        }
    }

    /** 在线试调：本人 AK 主键 + 目标工具与参数。 */
    public static class TryCallRequest {
        private String akId;
        private String toolName;
        private Map<String, Object> arguments;

        public String getAkId() {
            return akId;
        }

        public void setAkId(String akId) {
            this.akId = akId;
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
