package com.zifang.z.mcp.core.servicehub.security;

import com.zifang.z.mcp.core.servicehub.ServiceHubProperties;
import com.zifang.util.core.lang.StringUtil;

import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 出站目标安全校验：保存/发布做静态校验（协议/凭据/受限主机与 IP 字面量），
 * 实际发起请求前再做 DNS 解析校验，拒绝解析到内网/回环/链路本地/元数据等受限地址。
 * 域名白名单（子域后缀匹配）内的目标跳过受限地址拒绝，供内部服务域名放行。
 */
public class McpEgressGuard {

    private static final Pattern IPV4_QUAD = Pattern.compile("^\\d{1,3}(\\.\\d{1,3}){3}$");
    private static final Pattern DIGITS_AND_DOTS = Pattern.compile("^[0-9.]+$");
    private static final int MAX_URL_LENGTH = 2048;

    private final ServiceHubProperties properties;

    public McpEgressGuard(ServiceHubProperties properties) {
        this.properties = properties;
    }

    /** 静态校验：不解析 DNS，拒绝非法 URL、内嵌登录信息、localhost/metadata 主机与受限 IP 字面量。 */
    public static void validateUrl(String url, List<String> allowedHosts) {
        Target target = parse(url, allowedHosts);
        if (target.allowed) {
            return;
        }
        if (isBlockedHostname(target.host)) {
            throw new IllegalArgumentException("目标主机属于受限地址: " + target.host);
        }
        InetAddress literal = parseIpLiteral(target.host);
        if (literal != null && isRestrictedAddress(literal)) {
            throw new IllegalArgumentException("目标地址指向受限网络，已拒绝: " + target.host);
        }
    }

    /** 运行时校验：静态校验 + 解析全部地址并拒绝受限网络（白名单域名除外）。 */
    public void validateRuntime(String url) {
        List<String> allowedHosts = properties == null ? null : properties.getEgressAllowedHosts();
        Target target = parse(url, allowedHosts);
        if (target.allowed) {
            return;
        }
        if (isBlockedHostname(target.host)) {
            throw new IllegalArgumentException("目标主机属于受限地址: " + target.host);
        }
        InetAddress literal = parseIpLiteral(target.host);
        if (literal != null) {
            if (isRestrictedAddress(literal)) {
                throw new IllegalArgumentException("目标地址指向受限网络，已拒绝: " + target.host);
            }
            return;
        }
        InetAddress[] addresses;
        try {
            addresses = InetAddress.getAllByName(target.host);
        } catch (UnknownHostException e) {
            throw new IllegalArgumentException("目标主机无法解析: " + target.host);
        }
        if (addresses == null || addresses.length == 0) {
            throw new IllegalArgumentException("目标主机无法解析: " + target.host);
        }
        for (InetAddress address : addresses) {
            if (isRestrictedAddress(address)) {
                throw new IllegalArgumentException("目标地址指向受限网络，已拒绝: " + target.host);
            }
        }
    }

    private static Target parse(String url, List<String> allowedHosts) {
        String target = url == null ? "" : url.trim();
        if (target.isEmpty()) {
            throw new IllegalArgumentException("目标地址不能为空");
        }
        if (target.length() > MAX_URL_LENGTH) {
            throw new IllegalArgumentException("目标地址过长（上限 " + MAX_URL_LENGTH + " 字符）");
        }
        for (int i = 0; i < target.length(); i++) {
            char ch = target.charAt(i);
            if (ch <= 0x20 || ch == 0x7f || ch == '\\') {
                throw new IllegalArgumentException("目标地址包含非法字符");
            }
        }
        URI uri;
        try {
            uri = new URI(target);
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException("目标地址不是合法 URL");
        }
        String scheme = uri.getScheme();
        if (scheme == null
                || !("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme))) {
            throw new IllegalArgumentException("仅支持 http/https 地址");
        }
        if (uri.getRawUserInfo() != null) {
            throw new IllegalArgumentException("目标地址不允许包含登录信息");
        }
        String host = uri.getHost();
        if (host == null || host.trim().isEmpty()) {
            throw new IllegalArgumentException("目标地址缺少主机名");
        }
        int port = uri.getPort();
        if (port != -1 && (port < 1 || port > 65535)) {
            throw new IllegalArgumentException("目标端口不合法");
        }
        String normalized = normalizeHost(host);
        if (normalized.isEmpty() || normalized.indexOf('%') >= 0) {
            throw new IllegalArgumentException("目标主机名不合法");
        }
        boolean allowed = hostAllowed(normalized, allowedHosts);
        return new Target(normalized, allowed);
    }

    /** 域名白名单：精确匹配或以 "."+白名单项 结尾；IP/主机名统一小写并去尾点。 */
    private static boolean hostAllowed(String host, List<String> allowedHosts) {
        if (allowedHosts == null || allowedHosts.isEmpty()) {
            return false;
        }
        for (String entry : allowedHosts) {
            if (entry == null) {
                continue;
            }
            String allow = normalizeHost(entry.trim());
            while (allow.startsWith(".")) {
                allow = allow.substring(1);
            }
            if (allow.isEmpty()) {
                continue;
            }
            if (host.equals(allow) || host.endsWith("." + allow)) {
                return true;
            }
        }
        return false;
    }

    private static String normalizeHost(String host) {
        String value = StringUtil.trimToEmpty(host).toLowerCase(Locale.ROOT);
        if (value.startsWith("[") && value.endsWith("]")) {
            value = value.substring(1, value.length() - 1);
        }
        while (value.endsWith(".")) {
            value = value.substring(0, value.length() - 1);
        }
        return value;
    }

    private static boolean isBlockedHostname(String host) {
        if ("localhost".equals(host) || host.endsWith(".localhost")) {
            return true;
        }
        return "metadata".equals(host)
                || "metadata.google.internal".equals(host)
                || "instance-data".equals(host)
                || "instance-data.ec2.internal".equals(host);
    }

    /** 仅解析真正的 IP 字面量；数字/点号构成的非规范写法按非法字面量拒绝，防止十进制/短横形式绕过。 */
    private static InetAddress parseIpLiteral(String host) {
        boolean ipv6 = host.indexOf(':') >= 0;
        boolean numeric = DIGITS_AND_DOTS.matcher(host).matches();
        if (!ipv6 && !numeric) {
            return null;
        }
        if (!ipv6 && !IPV4_QUAD.matcher(host).matches()) {
            throw new IllegalArgumentException("目标主机不是合法 IP 地址: " + host);
        }
        try {
            return InetAddress.getByName(host);
        } catch (UnknownHostException e) {
            throw new IllegalArgumentException("目标主机不是合法 IP 地址: " + host);
        }
    }

    /** 受限地址：本机/回环/链路本地/站点本地/多播/保留段/CGNAT/文档段/IPv6 ULA。 */
    public static boolean isRestrictedAddress(InetAddress address) {
        if (address == null) {
            return true;
        }
        if (address.isAnyLocalAddress() || address.isLoopbackAddress()
                || address.isLinkLocalAddress() || address.isSiteLocalAddress()
                || address.isMulticastAddress()) {
            return true;
        }
        byte[] bytes = address.getAddress();
        if (bytes == null) {
            return true;
        }
        if (bytes.length == 4) {
            return isRestrictedIpv4(bytes);
        }
        if (bytes.length == 16) {
            byte[] mapped = ipv4Mapped(bytes);
            if (mapped != null) {
                return isRestrictedIpv4(mapped);
            }
            int first = bytes[0] & 0xff;
            if ((first & 0xfe) == 0xfc) {
                return true;
            }
            // 2001:db8::/32 文档段
            return first == 0x20 && (bytes[1] & 0xff) == 0x01
                    && (bytes[2] & 0xff) == 0x0d && (bytes[3] & 0xff) == 0xb8;
        }
        return true;
    }

    private static boolean isRestrictedIpv4(byte[] bytes) {
        int b0 = bytes[0] & 0xff;
        int b1 = bytes[1] & 0xff;
        int b2 = bytes[2] & 0xff;
        if (b0 == 0) {
            return true;
        }
        if (b0 == 100 && b1 >= 64 && b1 <= 127) {
            return true;
        }
        if (b0 == 192 && b1 == 0 && b2 == 0) {
            return true;
        }
        if (b0 == 192 && b1 == 0 && b2 == 2) {
            return true;
        }
        if (b0 == 198 && (b1 == 18 || b1 == 19)) {
            return true;
        }
        if (b0 == 198 && b1 == 51 && b2 == 100) {
            return true;
        }
        if (b0 == 203 && b1 == 0 && b2 == 113) {
            return true;
        }
        return b0 >= 240;
    }

    private static byte[] ipv4Mapped(byte[] bytes) {
        for (int i = 0; i < 10; i++) {
            if (bytes[i] != 0) {
                return null;
            }
        }
        if ((bytes[10] & 0xff) != 0xff || (bytes[11] & 0xff) != 0xff) {
            return null;
        }
        byte[] mapped = new byte[4];
        System.arraycopy(bytes, 12, mapped, 0, 4);
        return mapped;
    }

    private static final class Target {
        private final String host;
        private final boolean allowed;

        private Target(String host, boolean allowed) {
            this.host = host;
            this.allowed = allowed;
        }
    }
}
