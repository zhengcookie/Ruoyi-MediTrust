package com.ruoyi.system.service.blockchain;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import org.bouncycastle.jce.provider.BouncyCastleProvider;
import org.fisco.bcos.sdk.crypto.CryptoSuite;
import org.fisco.bcos.sdk.crypto.keypair.CryptoKeyPair;
import org.fisco.bcos.sdk.crypto.keystore.KeyTool;
import org.fisco.bcos.sdk.model.CryptoType;

import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.Security;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * #129：MediTrust 热账户「带口令的加密 PEM」读写工具。
 *
 * <p>背景：FISCO Java SDK 2.9.1 的 PEMKeyStore 只读明文 PKCS#8 PEM，配置文件里的 password 字段对 PEM
 * 不生效；直接把明文私钥路径交给 SDK 等于「口令形同虚设」。本类定义 MediTrust 自己的加密 PEM 格式，
 * 由后端在拿到 SDK Client 后解密并用 {@link CryptoSuite#setCryptoKeyPair} 注入热账户密钥，
 * SDK 本身永远不接触明文私钥。
 *
 * <p>格式（v1，Armor + JSON 信封）：
 * <pre>
 * -----BEGIN MEDITRUST ENCRYPTED EC PRIVATE KEY-----
 * {"version":1,"kdf":"PBKDF2WithHmacSHA256","iterations":210000,"cipher":"AES-256-GCM",
 *  "salt":"...","iv":"...","ciphertext":"..."}
 * -----END MEDITRUST ENCRYPTED EC PRIVATE KEY-----
 * </pre>
 * 明文是 secp256k1 私钥的 PKCS#8 DER；PBKDF2-HMAC-SHA256 派生 256 位密钥，
 * AES-256-GCM（12 字节 IV，128 位 tag，固定 AAD）认证加密，口令错误与密文篡改都会解密失败。
 * 本格式与 SDK 的明文 PEM 不兼容：把明文 PEM 传给 {@link #loadKeyPair(Path, char[])} 会被明确拒绝。
 */
public final class HotAccountPem {

    public static final String ARMOR_BEGIN = "-----BEGIN MEDITRUST ENCRYPTED EC PRIVATE KEY-----";
    public static final String ARMOR_END = "-----END MEDITRUST ENCRYPTED EC PRIVATE KEY-----";
    public static final int FORMAT_VERSION = 1;
    public static final String KDF = "PBKDF2WithHmacSHA256";
    public static final int DEFAULT_ITERATIONS = 210000;
    public static final String CIPHER = "AES-256-GCM";
    /** JCE 标准变换名（与信封里的展示名 CIPHER 区分）。 */
    private static final String JCE_CIPHER = "AES/GCM/NoPadding";
    /** 生成口令时的最小长度；读取时只要求非空（兼容历史文件）。 */
    public static final int MIN_NEW_PASSWORD_LENGTH = 12;

    private static final int SALT_BYTES = 16;
    private static final int IV_BYTES = 12;
    private static final int KEY_BITS = 256;
    private static final int TAG_BITS = 128;
    private static final byte[] AAD = "MediTrust hot account key v1".getBytes(StandardCharsets.UTF_8);
    private static final int MIN_ITERATIONS = 10000;
    private static final int MAX_ITERATIONS = 5000000;

    /**
     * 曾经提交进公开仓库 / 示例配置的旧账户地址（小写、带 0x）。它们永远不得进入 V2 白名单，
     * 也不得再作为后端热账户使用。列表同时被运维 CLI、网关加载与演练断言引用。
     */
    public static final Set<String> LEGACY_LEAKED_ADDRESSES = Collections.unmodifiableSet(new HashSet<String>(Arrays.asList(
            "0xb4f940e971b07ba2182176b6b068ad8aeb59aa42",
            "0xcb0e110725aabbeb9a4c889a6c87e0c92b62a9ba",
            "0x0f040e080dcb332c3653e66216466c3874879330",
            "0xbc4cba3f58a2bf623675ae567e5f8fd1a81dcc02"
    )));

    private HotAccountPem() {
    }

    /** 受口令保护的 PEM 错误（口令错误 / 文件损坏 / 不是本格式）。消息中绝不包含口令或私钥。 */
    public static class HotAccountPemException extends RuntimeException {
        public HotAccountPemException(String message) {
            super(message);
        }

        public HotAccountPemException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    private static void ensureProvider() {
        if (Security.getProvider(BouncyCastleProvider.PROVIDER_NAME) == null) {
            Security.addProvider(new BouncyCastleProvider());
        }
    }

    public static boolean isLeakedAddress(String address) {
        String normalized = normalizeAddress(address);
        return normalized != null && LEGACY_LEAKED_ADDRESSES.contains(normalized);
    }

    /** 旧泄露地址一律拒绝作为白名单成员 / 热账户 / owner。 */
    public static void requireNotLeakedAddress(String address, String role) {
        if (isLeakedAddress(address)) {
            throw new IllegalArgumentException("拒绝使用已泄露的旧账户地址作为 " + role + "：" + normalizeAddress(address));
        }
    }

    public static String normalizeAddress(String address) {
        if (address == null) {
            return null;
        }
        String s = address.trim().toLowerCase(Locale.ROOT);
        if (s.isEmpty()) {
            return null;
        }
        return s.startsWith("0x") ? s : ("0x" + s);
    }

    /** 加密 PKCS#8 私钥 DER 为带口令的 MediTrust 加密 PEM 文本。 */
    public static String encrypt(byte[] pkcs8PrivateKey, char[] password) {
        if (pkcs8PrivateKey == null || pkcs8PrivateKey.length == 0) {
            throw new IllegalArgumentException("待加密的私钥内容为空");
        }
        requirePassword(password);
        byte[] salt = randomBytes(SALT_BYTES);
        byte[] iv = randomBytes(IV_BYTES);
        byte[] cipherText = null;
        byte[] keyBytes = null;
        try {
            keyBytes = deriveKey(password, salt, DEFAULT_ITERATIONS, KEY_BITS);
            Cipher cipher = Cipher.getInstance(JCE_CIPHER);
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(keyBytes, "AES"), new GCMParameterSpec(TAG_BITS, iv));
            cipher.updateAAD(AAD);
            cipherText = cipher.doFinal(pkcs8PrivateKey);

            JSONObject envelope = new JSONObject();
            envelope.put("version", FORMAT_VERSION);
            envelope.put("kdf", KDF);
            envelope.put("iterations", DEFAULT_ITERATIONS);
            envelope.put("cipher", CIPHER);
            envelope.put("salt", Base64.getEncoder().encodeToString(salt));
            envelope.put("iv", Base64.getEncoder().encodeToString(iv));
            envelope.put("ciphertext", Base64.getEncoder().encodeToString(cipherText));
            return ARMOR_BEGIN + "\n" + envelope.toJSONString() + "\n" + ARMOR_END + "\n";
        } catch (GeneralSecurityException e) {
            throw new HotAccountPemException("热账户 PEM 加密失败: " + e.getClass().getSimpleName(), e);
        } finally {
            if (keyBytes != null) {
                Arrays.fill(keyBytes, (byte) 0);
            }
        }
    }

    /** 解密 MediTrust 加密 PEM 文本为 secp256k1 私钥。 */
    public static PrivateKey decryptPrivateKey(String armored, char[] password) {
        requirePassword(password);
        if (armored == null) {
            throw new HotAccountPemException("热账户 PEM 内容为空");
        }
        int begin = armored.indexOf(ARMOR_BEGIN);
        int end = armored.indexOf(ARMOR_END);
        if (begin < 0 || end < 0 || end <= begin) {
            throw new HotAccountPemException("不是受支持的 MediTrust 加密 PEM（缺少 BEGIN/END 标识）；拒绝加载明文私钥");
        }
        String body = armored.substring(begin + ARMOR_BEGIN.length(), end).trim();
        JSONObject envelope;
        try {
            envelope = JSON.parseObject(body);
        } catch (RuntimeException e) {
            throw new HotAccountPemException("热账户 PEM 信封损坏，无法解析", e);
        }
        if (envelope == null) {
            throw new HotAccountPemException("热账户 PEM 信封为空");
        }
        int version = envelope.getIntValue("version");
        if (version != FORMAT_VERSION) {
            throw new HotAccountPemException("不支持的 MediTrust 加密 PEM 版本: " + version);
        }
        if (!KDF.equals(envelope.getString("kdf")) || !CIPHER.equals(envelope.getString("cipher"))) {
            throw new HotAccountPemException("不支持的 MediTrust 加密 PEM 算法: kdf=" + envelope.getString("kdf")
                    + " cipher=" + envelope.getString("cipher"));
        }
        int iterations = envelope.getIntValue("iterations");
        if (iterations < MIN_ITERATIONS || iterations > MAX_ITERATIONS) {
            throw new HotAccountPemException("MediTrust 加密 PEM 的 PBKDF2 迭代次数越界: " + iterations);
        }
        byte[] salt;
        byte[] iv;
        byte[] cipherText;
        try {
            salt = Base64.getDecoder().decode(envelope.getString("salt"));
            iv = Base64.getDecoder().decode(envelope.getString("iv"));
            cipherText = Base64.getDecoder().decode(envelope.getString("ciphertext"));
        } catch (RuntimeException e) {
            throw new HotAccountPemException("热账户 PEM 信封字段损坏", e);
        }
        if (salt == null || salt.length != SALT_BYTES || iv == null || iv.length != IV_BYTES || cipherText == null || cipherText.length == 0) {
            throw new HotAccountPemException("热账户 PEM 信封字段长度不合法");
        }
        byte[] keyBytes = null;
        byte[] plain = null;
        try {
            keyBytes = deriveKey(password, salt, iterations, KEY_BITS);
            Cipher cipher = Cipher.getInstance(JCE_CIPHER);
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(keyBytes, "AES"), new GCMParameterSpec(TAG_BITS, iv));
            cipher.updateAAD(AAD);
            plain = cipher.doFinal(cipherText);
            ensureProvider();
            KeyFactory keyFactory = KeyFactory.getInstance("EC", BouncyCastleProvider.PROVIDER_NAME);
            return keyFactory.generatePrivate(new PKCS8EncodedKeySpec(plain));
        } catch (GeneralSecurityException e) {
            // AEADBadTagException / BadPaddingException：口令错误或密文被篡改，统一给出不泄露细节的提示
            throw new HotAccountPemException("热账户 PEM 解密失败：口令错误或文件已被篡改", e);
        } finally {
            if (keyBytes != null) {
                Arrays.fill(keyBytes, (byte) 0);
            }
            if (plain != null) {
                Arrays.fill(plain, (byte) 0);
            }
        }
    }

    /** 解密加密 PEM 文本并构造 FISCO SDK 的 CryptoKeyPair（地址与私钥一致）。 */
    public static CryptoKeyPair decryptToCryptoKeyPair(String armored, char[] password) {
        PrivateKey privateKey = decryptPrivateKey(armored, password);
        String hexPrivateKey = KeyTool.getHexedPrivateKey(privateKey);
        CryptoKeyPair keyPair = new CryptoSuite(CryptoType.ECDSA_TYPE).createKeyPair(hexPrivateKey);
        if (keyPair == null || keyPair.getAddress() == null) {
            throw new HotAccountPemException("热账户 PEM 解密后无法派生账户地址");
        }
        return keyPair;
    }

    /** 从磁盘读取 MediTrust 加密 PEM 并得到热账户 CryptoKeyPair。 */
    public static CryptoKeyPair loadKeyPair(Path path, char[] password) {
        if (path == null) {
            throw new HotAccountPemException("热账户 PEM 路径为空");
        }
        if (!Files.isRegularFile(path)) {
            throw new HotAccountPemException("热账户 PEM 文件不存在: " + path);
        }
        try {
            String armored = new String(Files.readAllBytes(path), StandardCharsets.UTF_8);
            CryptoKeyPair keyPair = decryptToCryptoKeyPair(armored, password);
            requireNotLeakedAddress(keyPair.getAddress(), "热账户");
            return keyPair;
        } catch (IOException e) {
            throw new HotAccountPemException("读取热账户 PEM 失败: " + path + " (" + e.getClass().getSimpleName() + ")", e);
        }
    }

    /** 新建一个 secp256k1 热账户，并把加密 PEM 以 0600 权限写入新文件（绝不覆盖已有文件）。 */
    public static CryptoKeyPair generateNew(Path outFile, char[] password) {
        if (outFile == null) {
            throw new IllegalArgumentException("热账户 PEM 输出路径为空");
        }
        requirePassword(password);
        if (password.length < MIN_NEW_PASSWORD_LENGTH) {
            throw new IllegalArgumentException("热账户 PEM 新口令至少 " + MIN_NEW_PASSWORD_LENGTH + " 个字符");
        }
        if (Files.exists(outFile)) {
            throw new HotAccountPemException("拒绝覆盖已有热账户 PEM 文件: " + outFile);
        }
        try {
            CryptoSuite suite = new CryptoSuite(CryptoType.ECDSA_TYPE);
            CryptoKeyPair keyPair = suite.createKeyPair();
            byte[] pkcs8 = keyPair.getKeyPair().getPrivate().getEncoded();
            String armored = encrypt(pkcs8, password);
            Path parent = outFile.toAbsolutePath().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.write(outFile, armored.getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            try {
                Files.setPosixFilePermissions(outFile, PosixFilePermissions.fromString("rw-------"));
            } catch (UnsupportedOperationException ignored) {
                // Windows 无 POSIX 权限模型；文件 ACL 由部署脚本/目录权限控制
            }
            Arrays.fill(pkcs8, (byte) 0);
            return keyPair;
        } catch (IOException e) {
            throw new HotAccountPemException("写入热账户 PEM 失败: " + outFile + " (" + e.getClass().getSimpleName() + ")", e);
        }
    }

    private static void requirePassword(char[] password) {
        if (password == null || password.length == 0) {
            throw new HotAccountPemException("热账户 PEM 口令不能为空（请通过环境变量 FISCO_ACCOUNT_PASSWORD 提供）");
        }
    }

    private static byte[] randomBytes(int len) {
        byte[] out = new byte[len];
        new SecureRandom().nextBytes(out);
        return out;
    }

    private static byte[] deriveKey(char[] password, byte[] salt, int iterations, int keyBits) throws GeneralSecurityException {
        PBEKeySpec spec = new PBEKeySpec(password, salt, iterations, keyBits);
        try {
            SecretKeyFactory factory = SecretKeyFactory.getInstance(KDF);
            return factory.generateSecret(spec).getEncoded();
        } finally {
            spec.clearPassword();
        }
    }
}
