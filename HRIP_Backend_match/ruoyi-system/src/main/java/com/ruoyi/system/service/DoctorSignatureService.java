package com.ruoyi.system.service;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;

import org.springframework.stereotype.Service;

/**
 * T3 S2：医生独立签名密钥对（与链账户无关）+ 私钥加密托管。
 *
 * <p>私钥用 AES-256-GCM 加密后存库（sign_priv_key_cipher），master key 来自环境变量/配置，
 * 不入库、不入 git。签名对象是病历内容哈希（content_hash）。
 */
@Service
public class DoctorSignatureService {

    public static final String MASTER_KEY_ENV = "MEDTRUST_SIGN_MASTER_KEY";
    public static final String MASTER_KEY_PROPERTY = "meditrust.evidence.sign-master-key";

    public static class KeyMaterial {
        private final String publicKeyBase64;
        private final String privateKeyCipher;

        public KeyMaterial(String publicKeyBase64, String privateKeyCipher) {
            this.publicKeyBase64 = publicKeyBase64;
            this.privateKeyCipher = privateKeyCipher;
        }

        public String getPublicKeyBase64() {
            return publicKeyBase64;
        }

        public String getPrivateKeyCipher() {
            return privateKeyCipher;
        }
    }

    public KeyMaterial generateKeyMaterial(String masterKey) throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("EC");
        kpg.initialize(new ECGenParameterSpec("secp256r1"));
        KeyPair kp = kpg.generateKeyPair();
        String pub = Base64.getEncoder().encodeToString(kp.getPublic().getEncoded());
        String privCipher = encryptPrivateKey(kp.getPrivate(), masterKey);
        return new KeyMaterial(pub, privCipher);
    }

    public String sign(String contentHash, String privateKeyCipher, String masterKey) throws Exception {
        PrivateKey privateKey = decryptPrivateKey(privateKeyCipher, masterKey);
        Signature signature = Signature.getInstance("SHA256withECDSA");
        signature.initSign(privateKey);
        signature.update(contentHash.getBytes(StandardCharsets.UTF_8));
        return Base64.getEncoder().encodeToString(signature.sign());
    }

    public boolean verify(String contentHash, String signatureBase64, String publicKeyBase64) {
        try {
            byte[] pubBytes = Base64.getDecoder().decode(publicKeyBase64);
            PublicKey publicKey = KeyFactory.getInstance("EC")
                    .generatePublic(new X509EncodedKeySpec(pubBytes));
            Signature signature = Signature.getInstance("SHA256withECDSA");
            signature.initVerify(publicKey);
            signature.update(contentHash.getBytes(StandardCharsets.UTF_8));
            return signature.verify(Base64.getDecoder().decode(signatureBase64));
        } catch (Exception e) {
            return false;
        }
    }

    public String encryptPrivateKey(PrivateKey privateKey, String masterKey) throws Exception {
        byte[] key = normalizeMasterKey(masterKey);
        byte[] iv = new byte[12];
        SecureRandom random = new SecureRandom();
        random.nextBytes(iv);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, iv));
        byte[] cipherText = cipher.doFinal(privateKey.getEncoded());
        byte[] packed = new byte[iv.length + cipherText.length];
        System.arraycopy(iv, 0, packed, 0, iv.length);
        System.arraycopy(cipherText, 0, packed, iv.length, cipherText.length);
        return Base64.getEncoder().encodeToString(packed);
    }

    public PrivateKey decryptPrivateKey(String privateKeyCipher, String masterKey) throws Exception {
        byte[] key = normalizeMasterKey(masterKey);
        byte[] packed = Base64.getDecoder().decode(privateKeyCipher);
        if (packed.length < 13) {
            throw new IllegalArgumentException("invalid private key cipher");
        }
        byte[] iv = new byte[12];
        byte[] cipherText = new byte[packed.length - 12];
        System.arraycopy(packed, 0, iv, 0, 12);
        System.arraycopy(packed, 12, cipherText, 0, cipherText.length);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, iv));
        byte[] encoded = cipher.doFinal(cipherText);
        return KeyFactory.getInstance("EC").generatePrivate(new PKCS8EncodedKeySpec(encoded));
    }

    public String resolveMasterKey(String configured) {
        if (configured != null && !configured.trim().isEmpty()) {
            return configured.trim();
        }
        String env = System.getenv(MASTER_KEY_ENV);
        if (env != null && !env.trim().isEmpty()) {
            return env.trim();
        }
        String prop = System.getProperty(MASTER_KEY_PROPERTY);
        if (prop != null && !prop.trim().isEmpty()) {
            return prop.trim();
        }
        throw new IllegalStateException("缺少签名主密钥：请配置 " + MASTER_KEY_PROPERTY + " 或环境变量 " + MASTER_KEY_ENV);
    }

    private byte[] normalizeMasterKey(String masterKey) {
        if (masterKey == null) {
            throw new IllegalArgumentException("masterKey is null");
        }
        String k = masterKey.trim();
        // hex-encoded 32 bytes
        if (k.matches("[0-9a-fA-F]{64}")) {
            byte[] out = new byte[32];
            for (int i = 0; i < out.length; i++) {
                int idx = i * 2;
                out[i] = (byte) Integer.parseInt(k.substring(idx, idx + 2), 16);
            }
            return out;
        }
        // raw 32-byte UTF-8 string
        byte[] raw = k.getBytes(StandardCharsets.UTF_8);
        if (raw.length == 32) {
            return raw;
        }
        // base64 of 32 bytes
        try {
            byte[] decoded = Base64.getDecoder().decode(k);
            if (decoded.length == 32) {
                return decoded;
            }
        } catch (IllegalArgumentException ignored) {
            // fall through
        }
        throw new IllegalArgumentException("masterKey must be 32 bytes (raw/base64) or 64 hex chars");
    }
}
