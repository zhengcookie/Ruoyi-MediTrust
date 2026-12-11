package com.ruoyi.system.service.impl;

import com.ruoyi.common.core.redis.RedisCache;
import com.ruoyi.system.service.VerificationCodeService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;

/**
 * 验证码不变量（CODE-01、CODE-02 的规则层）。
 *
 * <p>用一个 Map 顶替 Redis，重点验证行为而不是 Redis 本身：
 * 一次性、成功即销毁、5 次失败作废、发送冷却。
 */
@ExtendWith(MockitoExtension.class)
class VerificationCodeServiceTest {

    @Mock
    private RedisCache redisCache;

    private VerificationCodeService service;
    private final Map<String, Object> store = new HashMap<>();

    @BeforeEach
    void setUp() throws Exception {
        service = new VerificationCodeService();
        Field field = VerificationCodeService.class.getDeclaredField("redisCache");
        field.setAccessible(true);
        field.set(service, redisCache);

        lenient().when(redisCache.hasKey(anyString())).thenAnswer(inv -> store.containsKey(inv.getArgument(0)));
        lenient().doAnswer(inv -> {
            store.put(inv.getArgument(0), inv.getArgument(1));
            return null;
        }).when(redisCache).setCacheObject(anyString(), any(), anyInt(), any(TimeUnit.class));
        lenient().when(redisCache.getCacheObject(anyString())).thenAnswer(inv -> store.get(inv.getArgument(0)));
        lenient().when(redisCache.deleteObject(anyString())).thenAnswer(inv -> store.remove(inv.getArgument(0)) != null);
    }

    @Test
    @DisplayName("发出的验证码是 6 位数字")
    void issuedCodeIsSixDigits() {
        String code = service.issue("Patient@Example.com");
        assertEquals(6, code.length(), "验证码应为 6 位，实际: " + code);
        assertTrue(code.matches("\\d{6}"), "验证码应全为数字，实际: " + code);
    }

    @Test
    @DisplayName("验证码一次性：校验成功后立即失效")
    void codeIsSingleUse() {
        String code = service.issue("patient@example.com");
        assertTrue(service.verify("patient@example.com", code));
        assertFalse(service.verify("patient@example.com", code), "同一验证码不能重复使用");
    }

    @Test
    @DisplayName("大小写/空白不同的邮箱归一化后仍能匹配")
    void emailIsNormalized() {
        String code = service.issue("Patient@Example.com");
        assertTrue(service.verify("  patient@example.com  ", code));
    }

    @Test
    @DisplayName("错误验证码不通过，连续 5 次失败后作废")
    void tooManyFailuresInvalidateCode() {
        String code = service.issue("patient@example.com");
        String wrong = "000000".equals(code) ? "111111" : "000000";
        for (int i = 0; i < 5; i++) {
            assertFalse(service.verify("patient@example.com", wrong));
        }
        // 达上限后即使给出正确验证码也不再通过
        assertFalse(service.verify("patient@example.com", code), "失败次数达上限后必须作废");
    }

    @Test
    @DisplayName("未发送验证码时校验直接失败，不会 NPE")
    void verifyWithoutIssueFails() {
        assertFalse(service.verify("nobody@example.com", "123456"));
        assertFalse(service.verify(null, "123456"));
        assertFalse(service.verify("nobody@example.com", null));
    }

    @Test
    @DisplayName("发送冷却：60 秒内重复发送被拒绝")
    void cooldownBlocksResend() {
        service.issue("patient@example.com");
        boolean rejected = false;
        try {
            service.issue("patient@example.com");
        } catch (RuntimeException e) {
            rejected = true;
        }
        assertTrue(rejected, "冷却期内重复发送必须被拒绝");
    }

    @Test
    @DisplayName("邮箱脱敏后不泄露完整地址")
    void maskEmailHidesAddress() {
        assertEquals("p***t@example.com", VerificationCodeService.maskEmail("patient@example.com"));
        assertEquals("", VerificationCodeService.maskEmail(null));
        assertNotEquals("patient@example.com", VerificationCodeService.maskEmail("patient@example.com"));
    }
}
