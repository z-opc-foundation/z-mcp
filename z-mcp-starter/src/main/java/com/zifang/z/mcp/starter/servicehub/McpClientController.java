package com.zifang.z.mcp.starter.servicehub;

import com.zifang.z.mcp.api.dto.CallToolResult;
import com.zifang.z.mcp.api.dto.McpToolDto;
import com.zifang.z.mcp.api.exception.McpException;
import com.zifang.z.mcp.core.json.Wire;
import com.zifang.z.mcp.core.properties.McpProperties;
import com.zifang.z.mcp.core.registry.McpRegistry;
import com.zifang.z.mcp.core.security.TransportSecurityGuard;
import com.zifang.z.mcp.core.servicehub.ak.McpAkContext;
import com.zifang.z.mcp.core.servicehub.ak.McpAkIdentity;
import com.zifang.z.mcp.core.validation.JsonSchemaValidator;
import com.zifang.z.mcp.starter.mcp.define.McpAccessPolicy;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * MCP 客户端门面（future-brain /v1/client/mcp 的移植）：给外部 MCP 客户端
 * （或本进程试调）调用的 JSON-RPC 端点，只暴露 tools 能力。
 *
 * <p>信任源纪律：AK 是唯一身份凭据（{@code McpAkClientInterceptor} 已在
 * preHandle 还原归属主体到 {@link McpAkContext}，本类不再做鉴权）；
 * bearer 白名单不参与本端点（两套信任源并存等于没有信任源），
 * Origin/Host 传输闸与限流仍走 {@link TransportSecurityGuard}。
 * 请求头/请求体里的任何租户表达都不参与裁决——租户由 AK 反查。
 *
 * <p>可见性与可调性由容器里全部 {@link McpAccessPolicy} bean 裁决：
 * 任一 bean {@code isAuthenticated() && isAllowed(name)} 即放行（OR 组合，FB 同语义）；
 * starter 缺省装配恒拒绝兜底，不写策略时工具对门面不可见。
 */
@RestController
public class McpClientController {

    /** 门面路径（与 AK 拦截器挂载路径同源）。 */
    public static final String CLIENT_PATH = "/api/mcp/v1/client/mcp";

    /** 缺省广告的协议版本。 */
    private static final String PROTOCOL_VERSION = "2025-06-18";

    private final McpRegistry registry;
    private final McpProperties properties;
    private final TransportSecurityGuard guard;
    private final JsonSchemaValidator schemaValidator = new JsonSchemaValidator();
    private final List<McpAccessPolicy> policies;

    public McpClientController(McpRegistry registry, McpProperties properties,
                               TransportSecurityGuard guard,
                               ObjectProvider<McpAccessPolicy> policies) {
        this.registry = registry;
        this.properties = properties;
        this.guard = guard;
        List<McpAccessPolicy> resolved = new ArrayList<McpAccessPolicy>();
        for (McpAccessPolicy policy : policies) {
            resolved.add(policy);
        }
        this.policies = resolved;
    }

    /** JSON-RPC 入口：initialize / ping / tools/list / tools/call，通知回 202。 */
    @PostMapping(path = CLIENT_PATH, consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<String> handle(HttpServletRequest request,
                                         @RequestBody(required = false) String body) {
        // 1) 传输层闸：Origin/Host（bearer 白名单有意不参与，见类注释）
        TransportSecurityGuard.Violation violation = guard.checkTransport(
                trimToNull(request.getHeader("Origin")), guard.effectiveHost(request));
        if (violation != null) {
            return transportDenied(violation);
        }

        // 2) JSON-RPC 形状
        Object node;
        try {
            node = Wire.readOrThrow(body);
        } catch (Exception e) {
            return error(null, HttpStatus.BAD_REQUEST, McpException.PARSE_ERROR, "parse error");
        }
        if (!Wire.isObject(node)) {
            return error(null, HttpStatus.BAD_REQUEST, McpException.INVALID_REQUEST,
                    "request must be a JSON object");
        }
        Object id = Wire.hasKey(node, "id") ? Wire.toPlain(Wire.get(node, "id")) : null;
        boolean notification = !Wire.hasKey(node, "id") || Wire.get(node, "id") == null;
        String method = Wire.asText(Wire.get(node, "method"));
        if (method == null || method.isEmpty()) {
            return error(id, HttpStatus.BAD_REQUEST, McpException.INVALID_REQUEST,
                    "method is required");
        }

        // 3) 限流：按 AK 身份分桶，匿名形态（不会发生，拦截器已挡）退回来源 IP
        if (!guard.tryAcquire(bucketKey(request))) {
            return error(id, HttpStatus.TOO_MANY_REQUESTS, McpException.INVALID_REQUEST,
                    "rate limit exceeded");
        }

        if (notification) {
            // 通知不产生响应
            return ResponseEntity.accepted().build();
        }

        // 4) 方法分发
        try {
            if ("initialize".equals(method)) {
                return ok(id, initialize());
            }
            if ("ping".equals(method)) {
                return ok(id, new LinkedHashMap<String, Object>());
            }
            if ("tools/list".equals(method)) {
                return ok(id, toolsList());
            }
            if ("tools/call".equals(method)) {
                return ok(id, toolsCall(Wire.get(node, "params")));
            }
            return error(id, HttpStatus.OK, McpException.METHOD_NOT_FOUND,
                    "method not found: " + method);
        } catch (McpException e) {
            return error(id, HttpStatus.OK, e.getCode(), e.getMessage());
        }
    }

    // -------------------------------------------------------------- 方法实现

    private Map<String, Object> initialize() {
        Map<String, Object> capabilities = new LinkedHashMap<String, Object>();
        capabilities.put("tools", new LinkedHashMap<String, Object>());
        Map<String, Object> serverInfo = new LinkedHashMap<String, Object>();
        serverInfo.put("name", properties.getServerName());
        serverInfo.put("version", properties.getServerVersion());
        Map<String, Object> result = new LinkedHashMap<String, Object>();
        result.put("protocolVersion", PROTOCOL_VERSION);
        result.put("capabilities", capabilities);
        result.put("serverInfo", serverInfo);
        return result;
    }

    /** tools/list：只广告"当前 AK 可调"的工具（可见性=可调性，FB 同语义）。 */
    private Map<String, Object> toolsList() {
        List<Map<String, Object>> tools = new ArrayList<Map<String, Object>>();
        for (McpToolDto tool : registry.listTools()) {
            if (!allowed(tool.getName())) {
                continue;
            }
            Map<String, Object> item = new LinkedHashMap<String, Object>();
            item.put("name", tool.getName());
            if (tool.getTitle() != null) {
                item.put("title", tool.getTitle());
            }
            item.put("description", tool.getDescription() == null ? "" : tool.getDescription());
            item.put("inputSchema", schemaOf(tool));
            if (tool.getAnnotations() != null) {
                item.put("annotations", tool.getAnnotations().toWire());
            }
            tools.add(item);
        }
        Map<String, Object> result = new LinkedHashMap<String, Object>();
        result.put("tools", tools);
        return result;
    }

    private Map<String, Object> toolsCall(Object params) throws McpException {
        if (!Wire.isObject(params)) {
            throw McpException.invalidParams("params object with tool name is required");
        }
        String name = Wire.asText(Wire.get(params, "name"));
        if (name == null || name.isEmpty()) {
            throw McpException.invalidParams("tool name is required");
        }
        // 策略不放行与工具不存在同形应答，不泄露目录内容
        if (!allowed(name) || registry.lookup(name) == null) {
            throw McpException.toolNotFound(name);
        }
        Object argsNode = Wire.get(params, "arguments");
        Map<String, Object> arguments;
        if (argsNode == null) {
            arguments = new LinkedHashMap<String, Object>();
        } else if (Wire.isObject(argsNode)) {
            arguments = Wire.toMap(argsNode);
        } else {
            throw McpException.invalidParams("arguments must be an object");
        }
        // 入参校验：与协议层同规则，失败是 isError 而不是 JSON-RPC error
        McpRegistry.ToolEntry entry = registry.lookup(name);
        if (entry.schemaJson != null) {
            List<String> violations = schemaValidator.validate(
                    Wire.readOrThrow(entry.schemaJson), Wire.toPlain(arguments));
            if (!violations.isEmpty()) {
                return CallToolResult.executionError(
                        "参数校验失败：" + join(violations)).toWire();
            }
        }
        Object raw;
        try {
            raw = registry.call(name, arguments);
        } catch (McpException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return CallToolResult.executionError("工具调用被中断").toWire();
        } catch (Exception e) {
            String why = e.getMessage() == null || e.getMessage().isEmpty()
                    ? e.getClass().getSimpleName() : e.getMessage();
            return CallToolResult.executionError(why).toWire();
        }
        return shapeResult(raw);
    }

    /** 结果形状：CallToolResult 直传；String 文本；其余序列化成 JSON 文本+结构化双份。 */
    private Map<String, Object> shapeResult(Object raw) {
        if (raw instanceof CallToolResult) {
            return ((CallToolResult) raw).toWire();
        }
        if (raw == null) {
            return CallToolResult.of(new ArrayList<com.zifang.z.mcp.api.dto.ContentBlock>()).toWire();
        }
        if (raw instanceof String) {
            return CallToolResult.text((String) raw).toWire();
        }
        String json = Wire.write(raw);
        return CallToolResult.structured(raw, json).toWire();
    }

    // -------------------------------------------------------------- 辅助

    /** OR 组合裁决：任一策略同时认可已认证与放行即通过。 */
    private boolean allowed(String toolName) {
        for (McpAccessPolicy policy : policies) {
            if (policy.isAuthenticated() && policy.isAllowed(toolName)) {
                return true;
            }
        }
        return false;
    }

    private Object schemaOf(McpToolDto tool) {
        String schemaJson = tool.getInputSchemaJson();
        if (schemaJson == null || schemaJson.isEmpty()) {
            Map<String, Object> schema = new LinkedHashMap<String, Object>();
            schema.put("type", "object");
            return schema;
        }
        try {
            return Wire.toPlain(Wire.readOrThrow(schemaJson));
        } catch (Exception e) {
            Map<String, Object> schema = new LinkedHashMap<String, Object>();
            schema.put("type", "object");
            return schema;
        }
    }

    private String bucketKey(HttpServletRequest request) {
        McpAkIdentity identity = McpAkContext.get();
        if (identity != null && identity.getAkId() != null) {
            return "ak:" + identity.getAkId();
        }
        return "ip:" + request.getRemoteAddr();
    }

    private ResponseEntity<String> transportDenied(TransportSecurityGuard.Violation violation) {
        ResponseEntity.BodyBuilder builder = ResponseEntity.status(violation.httpStatus);
        if (violation.wwwAuthenticate != null) {
            builder.header("WWW-Authenticate", violation.wwwAuthenticate);
        }
        return builder.contentType(MediaType.APPLICATION_JSON)
                .body(Wire.write(errorBody(null, McpException.INVALID_REQUEST, violation.message)));
    }

    private ResponseEntity<String> ok(Object id, Map<String, Object> result) {
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("jsonrpc", "2.0");
        body.put("id", id);
        body.put("result", result);
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON)
                .body(Wire.write(body));
    }

    private ResponseEntity<String> error(Object id, HttpStatus status, int code, String message) {
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON)
                .body(Wire.write(errorBody(id, code, message)));
    }

    private Map<String, Object> errorBody(Object id, int code, String message) {
        Map<String, Object> error = new LinkedHashMap<String, Object>();
        error.put("code", code);
        error.put("message", message);
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("jsonrpc", "2.0");
        body.put("id", id);
        body.put("error", error);
        return body;
    }

    private static String join(List<String> parts) {
        StringBuilder out = new StringBuilder();
        for (String part : parts) {
            if (out.length() > 0) {
                out.append("；");
            }
            out.append(part);
        }
        return out.toString();
    }

    private static String trimToNull(String value) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
