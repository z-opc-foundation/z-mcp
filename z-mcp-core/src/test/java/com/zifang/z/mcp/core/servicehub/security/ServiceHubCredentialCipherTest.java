package com.zifang.z.mcp.core.servicehub.security;

import com.zifang.z.mcp.core.servicehub.ServiceHubException;
import com.zifang.z.mcp.core.servicehub.ServiceHubProperties;
import com.zifang.z.mcp.core.servicehub.domain.McpServiceEntity;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Cookie AES-256-GCM 加密器：加解密回环、随机 IV（同明文不同密文）、
 * 错误密钥/密钥版本解不开、AAD 绑定（换服务编码后密文失效）。
 */
class ServiceHubCredentialCipherTest {

    private static final String KEY_V1 = Base64.getEncoder()
            .encodeToString("11111111111111111111111111111111".getBytes());
    private static final String KEY_V2 = Base64.getEncoder()
            .encodeToString("22222222222222222222222222222222".getBytes());

    private ServiceHubProperties properties;
    private ServiceHubCredentialCipher cipher;

    @BeforeEach
    void setUp() {
        properties = new ServiceHubProperties();
        properties.setCookieKey(KEY_V1);
        properties.setCookieKeyVersion("1");
        cipher = new ServiceHubCredentialCipher(properties);
    }

    private static McpServiceEntity row(String tenant, String code) {
        McpServiceEntity row = new McpServiceEntity();
        row.setTenantCode(tenant);
        row.setCode(code);
        row.setStatus(McpServiceEntity.STATUS_DRAFT);
        return row;
    }

    @Test
    void roundTripRestoresCookie() {
        McpServiceEntity row = row("t1", "svc1");
        cipher.encrypt(row, "SESSION=abc; OTHER=xyz");
        assertTrue(row.getCookieCipher() != null && !row.getCookieCipher().isEmpty());
        assertEquals(12, Base64.getDecoder().decode(row.getCookieIv()).length);
        assertEquals("1", row.getCookieKeyVersion());
        assertEquals("SESSION=abc; OTHER=xyz", cipher.decrypt(row));
    }

    @Test
    void sameCookieEncryptsToDifferentCiphertext() {
        McpServiceEntity first = row("t1", "svc1");
        McpServiceEntity second = row("t1", "svc1");
        cipher.encrypt(first, "SESSION=abc");
        cipher.encrypt(second, "SESSION=abc");
        assertNotEquals(first.getCookieCipher(), second.getCookieCipher());
    }

    @Test
    void missingKeyFailsExplicitly() {
        properties.setCookieKey(null);
        McpServiceEntity row = row("t1", "svc1");
        ServiceHubException e = assertThrows(ServiceHubException.class,
                () -> cipher.encrypt(row, "SESSION=abc"));
        assertEquals(54006, e.getCode());
    }

    @Test
    void malformedKeyFailsExplicitly() {
        properties.setCookieKey(Base64.getEncoder().encodeToString(new byte[16]));
        McpServiceEntity row = row("t1", "svc1");
        assertThrows(ServiceHubException.class, () -> cipher.encrypt(row, "SESSION=abc"));
    }

    @Test
    void decryptFailsWithWrongKey() {
        McpServiceEntity row = row("t1", "svc1");
        cipher.encrypt(row, "SESSION=abc");
        properties.setCookieKey(KEY_V2);
        assertThrows(ServiceHubException.class, () -> cipher.decrypt(row));
    }

    @Test
    void previousKeyVersionStillDecrypts() {
        McpServiceEntity row = row("t1", "svc1");
        cipher.encrypt(row, "SESSION=abc");
        // 密钥轮换：当前切到 v2，v1 降为历史密钥
        properties.setCookieKey(KEY_V2);
        properties.setCookieKeyVersion("2");
        Map<String, String> previous = new LinkedHashMap<String, String>();
        previous.put("1", KEY_V1);
        properties.setPreviousCookieKeys(previous);
        assertEquals("SESSION=abc", cipher.decrypt(row));
        // 新加密写入新版本
        cipher.encrypt(row, "SESSION=def");
        assertEquals("2", row.getCookieKeyVersion());
        assertEquals("SESSION=def", cipher.decrypt(row));
    }

    @Test
    void aadBindingRejectsRelabeledRows() {
        McpServiceEntity row = row("t1", "svc1");
        cipher.encrypt(row, "SESSION=abc");
        // 把密文挪到另一个服务名下（跨服务密文替换攻击）必须解不开
        row.setCode("svc2");
        assertThrows(ServiceHubException.class, () -> cipher.decrypt(row));
    }

    @Test
    void tamperedCiphertextFails() {
        McpServiceEntity row = row("t1", "svc1");
        cipher.encrypt(row, "SESSION=abc");
        byte[] bytes = Base64.getDecoder().decode(row.getCookieCipher());
        bytes[0] ^= 0x01;
        row.setCookieCipher(Base64.getEncoder().encodeToString(bytes));
        assertThrows(ServiceHubException.class, () -> cipher.decrypt(row));
    }

    @Test
    void devDefaultKeyIsUsableWhenNothingConfigured() {
        ServiceHubProperties defaults = new ServiceHubProperties();
        ServiceHubCredentialCipher devCipher = new ServiceHubCredentialCipher(defaults);
        McpServiceEntity row = row("default", "svc1");
        devCipher.encrypt(row, "SESSION=abc");
        assertEquals("SESSION=abc", devCipher.decrypt(row));
        // 缺省版本号是 "1"
        assertEquals("1", row.getCookieKeyVersion());
    }
}
