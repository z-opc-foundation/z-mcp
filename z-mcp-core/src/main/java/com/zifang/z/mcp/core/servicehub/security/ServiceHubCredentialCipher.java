package com.zifang.z.mcp.core.servicehub.security;

import com.zifang.z.mcp.core.servicehub.ServiceHubException;
import com.zifang.z.mcp.core.servicehub.ServiceHubProperties;
import com.zifang.z.mcp.core.servicehub.ServiceHubStatusCode;
import com.zifang.z.mcp.core.servicehub.domain.McpServiceEntity;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * 上游 Cookie AES-256-GCM 加密（future-brain McpHubCredentialCipher 的移植），
 * 随机 IV；AAD 绑定租户/服务/密钥版本，阻止跨服务密文替换。
 * Cookie 明文以 String 进出，任何返回值不得写入日志或配置。
 */
public class ServiceHubCredentialCipher {

    private final ServiceHubProperties properties;
    private final SecureRandom random = new SecureRandom();

    public ServiceHubCredentialCipher(ServiceHubProperties properties) {
        this.properties = properties;
    }

    /** 保存 Cookie 只能调用此方法；缺密钥显式失败，不生成替代密钥。 */
    public void encrypt(McpServiceEntity row, String cookie) {
        try {
            byte[] iv = new byte[12];
            random.nextBytes(iv);
            row.setCookieKeyVersion(properties.getCookieKeyVersion());
            Cipher cipher = cipher(Cipher.ENCRYPT_MODE, row, iv);
            row.setCookieCipher(Base64.getEncoder().encodeToString(
                    cipher.doFinal(cookie.getBytes(StandardCharsets.UTF_8))));
            row.setCookieIv(Base64.getEncoder().encodeToString(iv));
        } catch (ServiceHubException e) {
            throw e;
        } catch (Exception e) {
            throw unavailable();
        }
    }

    /** 仅 runtime 与调试使用，返回值不能保存到服务配置或日志。 */
    public String decrypt(McpServiceEntity row) {
        try {
            byte[] iv = Base64.getDecoder().decode(row.getCookieIv());
            if (iv.length != 12) {
                throw unavailable();
            }
            byte[] bytes = cipher(Cipher.DECRYPT_MODE, row, iv)
                    .doFinal(Base64.getDecoder().decode(row.getCookieCipher()));
            return new String(bytes, StandardCharsets.UTF_8);
        } catch (ServiceHubException e) {
            throw e;
        } catch (Exception e) {
            throw unavailable();
        }
    }

    private Cipher cipher(int mode, McpServiceEntity row, byte[] iv) throws Exception {
        String version = row.getCookieKeyVersion() == null
                ? properties.getCookieKeyVersion() : row.getCookieKeyVersion();
        String key = version.equals(properties.getCookieKeyVersion())
                ? properties.getCookieKey()
                : properties.getPreviousCookieKeys().get(version);
        if (key == null || key.trim().isEmpty()) {
            throw unavailable();
        }
        byte[] decoded = Base64.getDecoder().decode(key);
        if (decoded.length != 32) {
            throw unavailable();
        }
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode, new SecretKeySpec(decoded, "AES"), new GCMParameterSpec(128, iv));
        cipher.updateAAD((row.getTenantCode() + "\n" + row.getCode() + "\n" + version)
                .getBytes(StandardCharsets.UTF_8));
        return cipher;
    }

    private ServiceHubException unavailable() {
        return new ServiceHubException(ServiceHubStatusCode.CREDENTIAL_UNAVAILABLE);
    }
}
