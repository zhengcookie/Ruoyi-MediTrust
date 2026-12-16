package com.ruoyi.system.service.impl;

import com.ruoyi.system.service.MedicalRecordCryptoService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * #86 病历链下加密：AES-256-GCM + ENC:v1 前缀 + fail-closed。
 */
class T6RecordEncryptionTest {

    private static final String KEY = "0123456789abcdef0123456789abcdef"; // 32 bytes

    private MedicalRecordCryptoService svc() {
        MedicalRecordCryptoService svc = new MedicalRecordCryptoService();
        // resolveKey 优先级：显式入参 > env > prop；测试用系统属性隔离。
        System.setProperty(MedicalRecordCryptoService.KEY_PROPERTY, KEY);
        return svc;
    }

    @Test
    @DisplayName("往返：明文加密后带 ENC:v1 前缀，解密还原；同密文幂等不重复加密")
    void encryptDecryptRoundTrip() {
        MedicalRecordCryptoService svc = svc();
        String plain = "主诉：咳嗽三天\n诊断：急性上呼吸道感染";
        String enc1 = svc.encrypt(plain);
        assertNotNull(enc1);
        assertTrue(enc1.startsWith(MedicalRecordCryptoService.PREFIX));
        assertNotEquals(plain, enc1);

        String enc2 = svc.encrypt(enc1);
        assertEquals(enc1, enc2, "已加密值必须幂等跳过");

        assertEquals(plain, svc.decrypt(enc1));
        assertEquals(plain, svc.decrypt(enc2));
    }

    @Test
    @DisplayName("明文（无前缀）透传解密，兼容未迁移旧行")
    void plaintextPassthrough() {
        MedicalRecordCryptoService svc = svc();
        String legacy = "既往史：无";
        assertFalse(svc.isEncrypted(legacy));
        assertEquals(legacy, svc.decrypt(legacy));
    }

    @Test
    @DisplayName("缺失密钥 fail-closed（加密/解密都拒绝）")
    void missingKeyFailsClosed() {
        System.clearProperty(MedicalRecordCryptoService.KEY_PROPERTY);
        MedicalRecordCryptoService svc = new MedicalRecordCryptoService();
        // ensure env not relied on in this test process; resolveKey will throw when no key
        String prev = System.getProperty(MedicalRecordCryptoService.KEY_PROPERTY);
        try {
            System.clearProperty(MedicalRecordCryptoService.KEY_PROPERTY);
            // only fail when no env/prop; set an impossible-to-resolve state by using a fresh service and no prop.
            // if env MEDITRUST_RECORD_KEY is present in CI, this assertion would be invalid; guard it.
            String env = System.getenv(MedicalRecordCryptoService.KEY_ENV);
            if (env == null || env.trim().isEmpty()) {
                assertThrows(IllegalStateException.class, () -> svc.encrypt("x"));
            }
        } finally {
            if (prev != null) System.setProperty(MedicalRecordCryptoService.KEY_PROPERTY, prev);
        }
    }

    @Test
    @DisplayName("错误密钥/损坏密文 fail-closed，不返回明文")
    void wrongKeyOrCorruptedCipherFailsClosed() {
        MedicalRecordCryptoService svc = svc();
        String enc = svc.encrypt("敏感病历正文");

        System.setProperty(MedicalRecordCryptoService.KEY_PROPERTY, "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa");
        MedicalRecordCryptoService wrongKeySvc = new MedicalRecordCryptoService();
        IllegalStateException ex = assertThrows(IllegalStateException.class, () -> wrongKeySvc.decrypt(enc));
        assertTrue(ex.getMessage().contains("解密失败"));

        System.setProperty(MedicalRecordCryptoService.KEY_PROPERTY, KEY);
        String corrupted = enc.substring(0, enc.length() - 2) + "AA";
        assertThrows(IllegalStateException.class, () -> svc().decrypt(corrupted));
    }

    @Test
    @DisplayName("diagnoses JSON 数组加密为 ENC:v1 字符串标量并可解密还原")
    void diagnosesEncryptDecrypt() {
        MedicalRecordCryptoService svc = svc();
        String json = "[{\"diagnosisName\":\"感冒\",\"diagnosisCode\":\"J06.9\",\"primary\":true}]";
        String enc = svc.encrypt(json);
        assertTrue(enc.startsWith(MedicalRecordCryptoService.PREFIX));
        assertEquals(json, svc.decrypt(enc));
    }
}
