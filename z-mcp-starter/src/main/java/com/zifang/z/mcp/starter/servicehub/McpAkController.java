package com.zifang.z.mcp.starter.servicehub;

import com.zifang.util.core.meta.Result;
import com.zifang.z.mcp.core.servicehub.ServiceHubException;
import com.zifang.z.mcp.core.servicehub.ak.McpAkEntity;
import com.zifang.z.mcp.core.servicehub.ak.McpAkService;
import com.zifang.z.mcp.core.servicehub.ak.McpAkConstants;
import com.zifang.z.meta.api.annotation.BizApi;
import com.zifang.util.core.meta.StatusCode;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 接入 AK 管理端点（future-brain AkController 的对位物）：签发、清单、启停。
 *
 * <p>归属纪律与试调一致：操作者取 {@code X-Tenant-Code}（缺省 default）与
 * {@code X-User-Id}（缺省 system），只允许操作归属本人的 AK。
 * ak_code 明文只在 create 响应里出现一次，其余一律脱敏展示；
 * 本波没有登录态体系，接口暂以这两个头标定操作者（后续波次接入统一登录后收紧）。
 */
@RestController
@RequestMapping("/api/mcp/v1/ak")
public class McpAkController {

    private final McpAkService akService;

    public McpAkController(McpAkService akService) {
        this.akService = akService;
    }

    /** 签发 AK：akCode 明文仅本次返回。 */
    @PostMapping("/create")
    @BizApi(summary = "签发 MCP AK", description = "签发归属当前用户的 MCP 接入 AK，明文仅本次返回", tags = {"z-mcp"})
    public Result<Map<String, Object>> create(@RequestBody(required = false) CreateRequest request,
                                              @RequestHeader(value = "X-Tenant-Code", required = false) String tenant,
                                              @RequestHeader(value = "X-User-Id", required = false) String actor) {
        String owner = actorOf(actor);
        String type = request == null || request.getOwnerType() == null
                ? McpAkConstants.OWNER_PERSONAL : request.getOwnerType();
        McpAkService.Issued issued = akService.issue(tenantOf(tenant),
                request == null ? null : request.getName(), type, owner,
                owner, request == null ? null : request.getDescription(), owner);
        Map<String, Object> data = new LinkedHashMap<String, Object>();
        data.put("akId", issued.getRow().getId());
        data.put("akCode", issued.getAkCode());
        data.put("akMasked", akService.maskedOf(issued.getRow()));
        return Result.success(data);
    }

    /** 本人 AK 清单（脱敏）。 */
    @PostMapping("/page")
    @BizApi(summary = "MCP AK 清单", description = "当前用户本人的 MCP AK 清单（脱敏）", tags = {"z-mcp"})
    public Result<List<Map<String, Object>>> page(
            @RequestBody(required = false) Map<String, Object> ignored,
            @RequestHeader(value = "X-Tenant-Code", required = false) String tenant,
            @RequestHeader(value = "X-User-Id", required = false) String actor) {
        List<Map<String, Object>> records = new ArrayList<Map<String, Object>>();
        for (McpAkEntity row : akService.listMine(tenantOf(tenant), actorOf(actor))) {
            records.add(view(row));
        }
        return Result.success(records);
    }

    /** 启用（仅本人 AK）。 */
    @PostMapping("/enable")
    @BizApi(summary = "启用 MCP AK", description = "启用归属本人的 MCP AK", tags = {"z-mcp"})
    public Result<Boolean> enable(@RequestBody AkIdRequest request,
                                  @RequestHeader(value = "X-Tenant-Code", required = false) String tenant,
                                  @RequestHeader(value = "X-User-Id", required = false) String actor) {
        akService.changeEnable(akId(request), true, tenantOf(tenant), actorOf(actor), actorOf(actor));
        return Result.success(Boolean.TRUE);
    }

    /** 停用（仅本人 AK）。 */
    @PostMapping("/disable")
    @BizApi(summary = "停用 MCP AK", description = "停用归属本人的 MCP AK", tags = {"z-mcp"})
    public Result<Boolean> disable(@RequestBody AkIdRequest request,
                                   @RequestHeader(value = "X-Tenant-Code", required = false) String tenant,
                                   @RequestHeader(value = "X-User-Id", required = false) String actor) {
        akService.changeEnable(akId(request), false, tenantOf(tenant), actorOf(actor), actorOf(actor));
        return Result.success(Boolean.TRUE);
    }

    // -------------------------------------------------------------- 辅助

    /** 对外视图：不携带 akCode 明文，只有脱敏形态。 */
    private Map<String, Object> view(McpAkEntity row) {
        Map<String, Object> item = new LinkedHashMap<String, Object>();
        item.put("akId", row.getId());
        item.put("akName", row.getAkName());
        item.put("akMasked", akService.maskedOf(row));
        item.put("ownerType", row.getOwnerType());
        item.put("ownerName", row.getOwnerName());
        item.put("description", row.getDescription());
        item.put("enable", row.getEnable());
        item.put("createTime", row.getCreateTime() == null ? null
                : row.getCreateTime().format(java.time.format.DateTimeFormatter.ISO_DATE_TIME));
        return item;
    }

    private static long akId(AkIdRequest request) {
        if (request == null || request.getAkId() == null) {
            throw new ServiceHubException(com.zifang.z.mcp.core.servicehub.ServiceHubStatusCode.PARAM_INVALID);
        }
        return request.getAkId();
    }

    private static String tenantOf(String tenant) {
        return tenant == null || tenant.trim().isEmpty() ? McpServiceController.DEFAULT_TENANT : tenant.trim();
    }

    private static String actorOf(String actor) {
        return actor == null || actor.trim().isEmpty() ? McpServiceController.DEFAULT_ACTOR : actor.trim();
    }

    /** 业务失败映射：与 McpServiceController 同款 Result 信封。 */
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

    // -------------------------------------------------------------- 请求体

    /** 签发请求。 */
    public static class CreateRequest {
        private String name;
        private String ownerType;
        private String description;

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }

        public String getOwnerType() {
            return ownerType;
        }

        public void setOwnerType(String ownerType) {
            this.ownerType = ownerType;
        }

        public String getDescription() {
            return description;
        }

        public void setDescription(String description) {
            this.description = description;
        }
    }

    /** 按 AK 主键操作。 */
    public static class AkIdRequest {
        private Long akId;

        public Long getAkId() {
            return akId;
        }

        public void setAkId(Long akId) {
            this.akId = akId;
        }
    }
}
