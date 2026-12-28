package com.ruoyi.system.service.blockchain;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.fisco.bcos.sdk.crypto.keypair.CryptoKeyPair;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * #129：带口令的热账户加密 PEM —— 正确口令可解密、错误口令/篡改 fail-closed、明文 PEM 被拒、泄露旧地址被拒。
 */
class HotAccountPemTest {

    private static final String PASSWORD = "MediTrust-HotAccount-Test-Passw0rd!";

    @Test
    void generateEncryptAndDecryptRoundTripsToSameAddress(@TempDir Path dir) throws Exception {
        Path out = dir.resolve("hot-account.pem");
        CryptoKeyPair created = HotAccountPem.generateNew(out, PASSWORD.toCharArray());
        String text = new String(Files.readAllBytes(out), StandardCharsets.UTF_8);
        assertTrue(text.contains(HotAccountPem.ARMOR_BEGIN), "armor BEGIN");
        assertTrue(text.contains(HotAccountPem.ARMOR_END), "armor END");
        assertFalse(text.contains(created.getHexPrivateKey()), "plaintext private key must not appear in file");
        assertFalse(text.contains("BEGIN PRIVATE KEY"), "file is not a plaintext PKCS#8 PEM");

        CryptoKeyPair loaded = HotAccountPem.loadKeyPair(out, PASSWORD.toCharArray());
        assertEquals(created.getAddress(), loaded.getAddress());
        assertEquals(created.getHexPublicKey(), loaded.getHexPublicKey());
        assertEquals(created.getHexPrivateKey(), loaded.getHexPrivateKey());
        assertFalse(HotAccountPem.isLeakedAddress(loaded.getAddress()));
    }

    @Test
    void wrongPasswordFailsClosedWithoutLeakingSecret(@TempDir Path dir) throws Exception {
        Path out = dir.resolve("hot-account.pem");
        CryptoKeyPair created = HotAccountPem.generateNew(out, PASSWORD.toCharArray());
        HotAccountPem.HotAccountPemException ex = assertThrows(HotAccountPem.HotAccountPemException.class,
                () -> HotAccountPem.loadKeyPair(out, "wrong-password-123".toCharArray()));
        assertTrue(ex.getMessage().contains("解密失败"), ex.getMessage());
        assertFalse(ex.getMessage().contains(created.getHexPrivateKey()));
        assertFalse(ex.getMessage().contains("wrong-password-123"));
    }

    @Test
    void emptyPasswordIsRejectedEverywhere(@TempDir Path dir) {
        Path out = dir.resolve("hot-account.pem");
        assertThrows(HotAccountPem.HotAccountPemException.class,
                () -> HotAccountPem.generateNew(out, new char[0]));
        assertFalse(Files.exists(out), "nothing written for empty password");
        assertThrows(HotAccountPem.HotAccountPemException.class,
                () -> HotAccountPem.loadKeyPair(out, new char[0]));
    }

    @Test
    void shortPasswordRejectedForNewAccount(@TempDir Path dir) {
        Path out = dir.resolve("hot-account.pem");
        assertThrows(IllegalArgumentException.class,
                () -> HotAccountPem.generateNew(out, "short".toCharArray()));
        assertFalse(Files.exists(out));
    }

    @Test
    void generateNeverOverwritesExistingFile(@TempDir Path dir) throws Exception {
        Path out = dir.resolve("hot-account.pem");
        CryptoKeyPair first = HotAccountPem.generateNew(out, PASSWORD.toCharArray());
        byte[] before = Files.readAllBytes(out);
        assertThrows(HotAccountPem.HotAccountPemException.class,
                () -> HotAccountPem.generateNew(out, PASSWORD.toCharArray()));
        assertArrayEquals(before, Files.readAllBytes(out));
        assertEquals(first.getAddress(), HotAccountPem.loadKeyPair(out, PASSWORD.toCharArray()).getAddress());
    }

    @Test
    void tamperedCiphertextIsRejected(@TempDir Path dir) throws Exception {
        Path out = dir.resolve("hot-account.pem");
        HotAccountPem.generateNew(out, PASSWORD.toCharArray());
        String text = new String(Files.readAllBytes(out), StandardCharsets.UTF_8);
        // 翻转 base64 ciphertext 中的一个字符
        int ctIdx = text.indexOf("\"ciphertext\":\"");
        int pos = ctIdx + "\"ciphertext\":\"".length() + 4;
        char c = text.charAt(pos);
        char replaced = (c == 'A') ? 'B' : 'A';
        String tampered = text.substring(0, pos) + replaced + text.substring(pos + 1);
        assertThrows(HotAccountPem.HotAccountPemException.class,
                () -> HotAccountPem.decryptToCryptoKeyPair(tampered, PASSWORD.toCharArray()));
    }

    @Test
    void plaintextSdkPemIsRejected() {
        String plain = "-----BEGIN PRIVATE KEY-----\nMIGHAgEAMBMGByqGSM49AgEGCCqGSM49AwEHBG0wawIBAQQg\n-----END PRIVATE KEY-----\n";
        HotAccountPem.HotAccountPemException ex = assertThrows(HotAccountPem.HotAccountPemException.class,
                () -> HotAccountPem.decryptToCryptoKeyPair(plain, PASSWORD.toCharArray()));
        assertTrue(ex.getMessage().contains("拒绝加载明文私钥"), ex.getMessage());
    }

    @Test
    void legacyLeakedAddressesAreRecognisedInAnyCaseAndWithoutPrefix() {
        assertTrue(HotAccountPem.isLeakedAddress("0xB4F940E971B07BA2182176B6B068AD8AEB59AA42"));
        assertTrue(HotAccountPem.isLeakedAddress("b4f940e971b07ba2182176b6b068ad8aeb59aa42"));
        assertTrue(HotAccountPem.isLeakedAddress("0xbc4cba3f58a2bf623675ae567e5f8fd1a81dcc02"));
        assertFalse(HotAccountPem.isLeakedAddress("0x0000000000000000000000000000000000000001"));
        assertThrows(IllegalArgumentException.class,
                () -> HotAccountPem.requireNotLeakedAddress("0xb4f940e971b07ba2182176b6b068ad8aeb59aa42", "submitter"));
    }

    @Test
    void freshGeneratedAccountIsNotOneOfLeakedAddresses(@TempDir Path dir) {
        CryptoKeyPair kp = HotAccountPem.generateNew(dir.resolve("a.pem"), PASSWORD.toCharArray());
        assertFalse(HotAccountPem.LEGACY_LEAKED_ADDRESSES.contains(HotAccountPem.normalizeAddress(kp.getAddress())));
        assertEquals(42, kp.getAddress().length());
        assertTrue(kp.getAddress().startsWith("0x"));
    }
}
