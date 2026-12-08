package com.zifang.z.mcp.core.servicehub.security;

import com.zifang.z.mcp.core.servicehub.domain.McpServiceEntity;
import org.springframework.util.StringUtils;

/**
 * 上游鉴权方式（future-brain McpAuthType 的移植）：
 * none 无鉴权 / cookie 直带 Cookie / password 账密换会话 / ak 上游 AK 请求头。
 *
 * <p>存量行 auth_type 为空：有密文即历史 Cookie，否则按无鉴权处理。
 */
public final class McpAuthType {

    public static final String NONE = "none";
    public static final String COOKIE = "cookie";
    public static final String PASSWORD = "password";
    public static final String AK = "ak";

    private McpAuthType() {
    }

    /** 是否为合法的鉴权方式取值。 */
    public static boolean valid(String type) {
        return NONE.equals(type) || COOKIE.equals(type) || PASSWORD.equals(type) || AK.equals(type);
    }

    /** 行内鉴权方式归一：空 auth_type 按历史语义回退（有密文=cookie，否则 none）。 */
    public static String of(McpServiceEntity row) {
        if (StringUtils.hasText(row.getAuthType())) {
            return row.getAuthType().trim();
        }
        return StringUtils.hasText(row.getCookieCipher()) ? COOKIE : NONE;
    }
}
