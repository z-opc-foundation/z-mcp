package com.zifang.z.mcp.core.servicehub.security;

import com.zifang.z.mcp.core.json.Wire;
import org.springframework.util.StringUtils;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 上游鉴权凭据明文模型（future-brain McpCredential 的移植）：整体以 JSON 加密后落
 * mcp_service 的密文三列，绝不进 draft/published 配置快照、日志与接口返回。
 *
 * <p>JSON 序列化走本仓 Wire 门面（主源码零 Jackson）；历史行直接存裸 Cookie 串，
 * 解析时按 cookie 类型兼容。
 */
public final class McpCredential {

    private final String type;
    private final String cookie;
    private final String accountNo;
    private final String password;
    private final String ak;

    private McpCredential(String type, String cookie, String accountNo, String password, String ak) {
        this.type = type;
        this.cookie = cookie;
        this.accountNo = accountNo;
        this.password = password;
        this.ak = ak;
    }

    public static McpCredential cookie(String cookie) {
        return new McpCredential(McpAuthType.COOKIE, cookie, null, null, null);
    }

    public static McpCredential password(String accountNo, String password) {
        return new McpCredential(McpAuthType.PASSWORD, null, accountNo, password, null);
    }

    public static McpCredential ak(String ak) {
        return new McpCredential(McpAuthType.AK, null, null, null, ak);
    }

    /** 解析解密后的明文；历史行裸 Cookie 串按 cookie 类型兼容，非法 JSON 同样兜底。 */
    public static McpCredential parse(String plain) {
        if (!StringUtils.hasText(plain)) {
            return null;
        }
        String text = plain.trim();
        if (!text.startsWith("{")) {
            return cookie(text);
        }
        Map<String, Object> node = Wire.toMap(Wire.read(text));
        if (node != null) {
            String type = text(node.get("type"));
            if (McpAuthType.COOKIE.equals(type)) {
                return cookie(text(node.get("cookie")));
            }
            if (McpAuthType.PASSWORD.equals(type)) {
                return password(text(node.get("accountNo")), text(node.get("password")));
            }
            if (McpAuthType.AK.equals(type)) {
                return ak(text(node.get("ak")));
            }
        }
        // 非法 JSON 按历史裸 Cookie 处理
        return cookie(text);
    }

    /** 凭据 JSON 信封明文；只交给加密器，不进任何返回值。 */
    public String toJson() {
        Map<String, Object> node = new LinkedHashMap<String, Object>();
        node.put("type", type);
        if (McpAuthType.COOKIE.equals(type)) {
            node.put("cookie", cookie);
        } else if (McpAuthType.PASSWORD.equals(type)) {
            node.put("accountNo", accountNo);
            node.put("password", password);
        } else if (McpAuthType.AK.equals(type)) {
            node.put("ak", ak);
        }
        return Wire.write(node);
    }

    /** 凭据是否完整（与类型匹配的必备字段齐备）。 */
    public boolean isComplete() {
        if (McpAuthType.COOKIE.equals(type)) {
            return StringUtils.hasText(cookie);
        }
        if (McpAuthType.PASSWORD.equals(type)) {
            return StringUtils.hasText(accountNo) && StringUtils.hasText(password);
        }
        if (McpAuthType.AK.equals(type)) {
            return StringUtils.hasText(ak);
        }
        return false;
    }

    public String getType() {
        return type;
    }

    public String getCookie() {
        return cookie;
    }

    public String getAccountNo() {
        return accountNo;
    }

    public String getPassword() {
        return password;
    }

    public String getAk() {
        return ak;
    }

    private static String text(Object value) {
        return value instanceof String ? (String) value : "";
    }
}
