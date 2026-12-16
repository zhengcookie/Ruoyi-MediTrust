package com.ruoyi.system.service;

import com.alibaba.fastjson2.JSON;
import com.ruoyi.system.domain.MedicalRecordDiagnosis;
import org.springframework.stereotype.Service;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;

/**
 * #86 病历链下加密（AES-256-GCM）。
 *
 * <p>密文格式固定为 {@code ENC:v1:<base64(iv + ciphertext + tag)>}，便于识别与幂等迁移。
 * 密钥独立于签名主密钥：{@value #KEY_ENV} / {@value #KEY_PROPERTY}。
 */
@Service
public class MedicalRecordCryptoService {

    public static final String PREFIX = "ENC:v1:";
    public static final String KEY_ENV = "MEDITRUST_RECORD_KEY";
    public static final String KEY_PROPERTY = "meditrust.record.key";

    private static final int IV_LEN = 12;
    private static final int GCM_TAG_BITS = 128;

    public boolean isEncrypted(String value) {
        return value != null && value.startsWith(PREFIX);
    }

    public String encrypt(String plaintext) {
        if (plaintext == null) {
            return null;
        }
        if (isEncrypted(plaintext)) {
            return plaintext;
        }
        try {
            byte[] key = normalizeKey(resolveKey(null));
            byte[] iv = new byte[IV_LEN];
            new SecureRandom().nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(GCM_TAG_BITS, iv));
            byte[] cipherText = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            byte[] packed = new byte[iv.length + cipherText.length];
            System.arraycopy(iv, 0, packed, 0, iv.length);
            System.arraycopy(cipherText, 0, packed, iv.length, cipherText.length);
            return PREFIX + Base64.getEncoder().encodeToString(packed);
        } catch (IllegalStateException | IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("病历字段加密失败", e);
        }
    }

    public String decrypt(String value) {
        if (value == null) {
            return null;
        }
        if (!isEncrypted(value)) {
            return value;
        }
        try {
            byte[] key = normalizeKey(resolveKey(null));
            byte[] packed = Base64.getDecoder().decode(value.substring(PREFIX.length()));
            if (packed.length < IV_LEN + 1) {
                throw new IllegalArgumentException("invalid encrypted record payload");
            }
            byte[] iv = new byte[IV_LEN];
            byte[] cipherText = new byte[packed.length - IV_LEN];
            System.arraycopy(packed, 0, iv, 0, IV_LEN);
            System.arraycopy(packed, IV_LEN, cipherText, 0, cipherText.length);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(GCM_TAG_BITS, iv));
            return new String(cipher.doFinal(cipherText), StandardCharsets.UTF_8);
        } catch (IllegalStateException | IllegalArgumentException e) {
            throw new IllegalStateException("病历字段解密失败：密钥错误或密文损坏", e);
        } catch (Exception e) {
            throw new IllegalStateException("病历字段解密失败：密钥错误或密文损坏", e);
        }
    }

    /**
     * 诊断列表加密：序列化为 JSON 后加密，返回 ENC:v1 密文（作为 JSON 字符串标量存储）。
     * null 保持 null（旧病历未迁移字段）；空列表加密后仍可区分。
     */
    public String encryptDiagnoses(List<MedicalRecordDiagnosis> diagnoses) {
        if (diagnoses == null) {
            return null;
        }
        return encrypt(JSON.toJSONString(diagnoses));
    }

    public List<MedicalRecordDiagnosis> decryptDiagnoses(String rawColumnValue) {
        if (rawColumnValue == null) {
            return null;
        }
        String trimmed = rawColumnValue.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        // 密文 JSON 字符串标量："ENC:v1:..."
        if (trimmed.startsWith("\"") && trimmed.endsWith("\"")) {
            String unquoted = JSON.parseObject(trimmed, String.class);
            if (isEncrypted(unquoted)) {
                String plainJson = decrypt(unquoted);
                return parseDiagnosesJson(plainJson);
            }
            // 非密文 JSON 字符串（不应出现），按原样尝试解析
            return parseDiagnosesJson(unquoted);
        }
        // 直接密文（容错）
        if (isEncrypted(trimmed)) {
            return parseDiagnosesJson(decrypt(trimmed));
        }
        // 旧明文 JSON 数组
        return parseDiagnosesJson(trimmed);
    }

    private List<MedicalRecordDiagnosis> parseDiagnosesJson(String json) {
        if (json == null) {
            return null;
        }
        String trimmed = json.trim();
        if (trimmed.isEmpty() || "null".equals(trimmed)) {
            return null;
        }
        return JSON.parseObject(trimmed, new com.alibaba.fastjson2.TypeReference<List<MedicalRecordDiagnosis>>() { });
    }

    public String resolveKey(String configured) {
        if (configured != null && !configured.trim().isEmpty()) {
            return configured.trim();
        }
        String env = System.getenv(KEY_ENV);
        if (env != null && !env.trim().isEmpty()) {
            return env.trim();
        }
        String prop = System.getProperty(KEY_PROPERTY);
        if (prop != null && !prop.trim().isEmpty()) {
            return prop.trim();
        }
        throw new IllegalStateException("缺少病历加密密钥：请配置 " + KEY_PROPERTY + " 或环境变量 " + KEY_ENV);
    }

    private byte[] normalizeKey(String key) {
        if (key == null) {
            throw new IllegalArgumentException("record key is null");
        }
        String k = key.trim();
        if (k.matches("[0-9a-fA-F]{64}")) {
            byte[] out = new byte[32];
            for (int i = 0; i < out.length; i++) {
                int idx = i * 2;
                out[i] = (byte) Integer.parseInt(k.substring(idx, idx + 2), 16);
            }
            return out;
        }
        byte[] raw = k.getBytes(StandardCharsets.UTF_8);
        if (raw.length == 32) {
            return raw;
        }
        try {
            byte[] decoded = Base64.getDecoder().decode(k);
            if (decoded.length == 32) {
                return decoded;
            }
        } catch (IllegalArgumentException ignored) {
            // fall through
        }
        throw new IllegalArgumentException("record key must be 32 bytes (raw/base64) or 64 hex chars");
    }
}
