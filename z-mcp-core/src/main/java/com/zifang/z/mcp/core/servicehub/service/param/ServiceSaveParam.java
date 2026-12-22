package com.zifang.z.mcp.core.servicehub.service.param;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * MCP 服务保存参数（与前端契约逐字段对齐：{code,name,description,baseUrl,authType,
 * cookie,accountNo,password,ak,clearCredential,tools,create}）；
 * 凭据字段为输入明文，任何查询/返回路径不携带。
 */
public class ServiceSaveParam {

    /** 服务业务编码；新建必填，更新时忽略（以定位码为准） */
    private String code;
    private String name;
    private String description;
    /** 上游 HTTP 基址 */
    private String baseUrl;
    /** 上游鉴权方式：none/cookie/password/ak；空=按历史 cookie 语义兼容 */
    private String authType;
    /** 上游 Cookie 明文（authType=cookie）；空/null 表示保持原值 */
    private String cookie;
    /** 上游账号（authType=password） */
    private String accountNo;
    /** 上游密码明文（authType=password） */
    private String password;
    /** 上游 AK 明文（authType=ak），以 X-Z-AK 头注入 */
    private String ak;
    /** authType=ak 时注入的请求头名称；空用默认 X-Z-AK */
    private String authHeader;
    /** authType=ak 时的值模板：&lt;...&gt; 为调用时填入凭据的槽位，空直接用凭据值 */
    private String authValueTemplate;
    /** 置 true 时清空已存凭据（三密文列写 NULL），与"给了新凭据"互斥 */
    private boolean clearCredential;
    /** 历史字段，等同 clearCredential */
    private boolean clearCookie;
    private List<ToolParam> tools;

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

    public String getCookie() {
        return cookie;
    }

    public void setCookie(String cookie) {
        this.cookie = cookie;
    }

    public List<ToolParam> getTools() {
        return tools;
    }

    public void setTools(List<ToolParam> tools) {
        this.tools = tools;
    }

    /** 服务下一条 HTTP 接口包装定义。 */
    public static class ToolParam {
        private String name;
        private String description;
        /** 参数 JSON Schema（object 根，支持嵌套）；原始 Map，形态交给校验器裁决 */
        private Map<String, Object> schema;
        private String method;
        private String path;
        /** query 参数模板：key -> "{占位}"；原始 Map，值必须是文本 */
        private Map<String, Object> query;
        /** header 模板：key -> "{占位}"；原始 Map，值必须是文本 */
        private Map<String, Object> headers;
        /** 请求体模板，任意 JSON 结构 */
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

    /** 便捷构造：测试与内部装配用。 */
    public static ToolParam tool(String name, String description,
                                 Map<String, Object> schema, String method, String path) {
        ToolParam tool = new ToolParam();
        tool.setName(name);
        tool.setDescription(description);
        tool.setSchema(schema);
        tool.setMethod(method);
        tool.setPath(path);
        return tool;
    }

    public static List<ToolParam> tools(ToolParam... items) {
        List<ToolParam> list = new ArrayList<ToolParam>();
        for (ToolParam item : items) {
            list.add(item);
        }
        return list;
    }
}
