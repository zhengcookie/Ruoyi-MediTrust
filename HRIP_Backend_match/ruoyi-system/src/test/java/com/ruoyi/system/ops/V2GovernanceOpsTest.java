package com.ruoyi.system.ops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;

import org.fisco.bcos.sdk.crypto.CryptoSuite;
import org.fisco.bcos.sdk.crypto.hash.Keccak256;
import org.fisco.bcos.sdk.crypto.keypair.CryptoKeyPair;
import org.fisco.bcos.sdk.model.CryptoType;
import org.fisco.bcos.sdk.model.TransactionReceipt;
import org.junit.jupiter.api.Test;

import com.ruoyi.system.service.DoctorSignatureService;
import com.ruoyi.system.service.blockchain.HotAccountPem;

/** #129：V2 治理工具纯函数单测（不依赖链）。 */
class V2GovernanceOpsTest {

    private static final String MASTER = "MediTrustDemoMasterKey_2026_32B!";

    @Test
    void runtimeCodeHashIsKeccak256OfRuntimeBytesWith0xPrefix() {
        String code = "0x6080604052";
        String expected = "0x" + Keccak256.calculateHash(org.fisco.bcos.sdk.utils.Hex.decode(code.substring(2)));
        String actual = V2GovernanceOps.runtimeCodeHash(code);
        assertEquals(expected.toLowerCase(), actual);
        assertEquals(66, actual.length());
        assertTrue(actual.matches("^0x[0-9a-f]{64}$"));
        assertEquals(actual, V2GovernanceOps.runtimeCodeHash(code.toUpperCase().replace("0X", "0x")));
        assertThrows(IllegalArgumentException.class, () -> V2GovernanceOps.runtimeCodeHash(null));
        assertThrows(IllegalArgumentException.class, () -> V2GovernanceOps.runtimeCodeHash(""));
    }

    @Test
    void validatesRealDoctorPublicKeyAndRejectsGarbage() throws Exception {
        DoctorSignatureService service = new DoctorSignatureService();
        DoctorSignatureService.KeyMaterial km = service.generateKeyMaterial(MASTER);
        assertNotNull(km.getPublicKeyBase64());
        V2GovernanceOps.validateDoctorPubKey(km.getPublicKeyBase64());
        assertTrue(km.getPublicKeyBase64().getBytes(StandardCharsets.UTF_8).length <= 256);

        assertThrows(IllegalArgumentException.class, () -> V2GovernanceOps.validateDoctorPubKey(null));
        assertThrows(IllegalArgumentException.class, () -> V2GovernanceOps.validateDoctorPubKey("   "));
        assertThrows(IllegalArgumentException.class, () -> V2GovernanceOps.validateDoctorPubKey("not-a-key"));
        assertThrows(IllegalArgumentException.class, () -> V2GovernanceOps.validateDoctorPubKey("AAAA"));
        // 超过合约 256 字节上限
        StringBuilder big = new StringBuilder();
        for (int i = 0; i < 300; i++) {
            big.append('A');
        }
        assertThrows(IllegalArgumentException.class, () -> V2GovernanceOps.validateDoctorPubKey(big.toString()));
    }

    @Test
    void parseDoctorKeyLinesSkipsCommentsAndDeduplicates() throws Exception {
        DoctorSignatureService.KeyMaterial a = new DoctorSignatureService().generateKeyMaterial(MASTER);
        DoctorSignatureService.KeyMaterial b = new DoctorSignatureService().generateKeyMaterial(MASTER);
        List<String> lines = Arrays.asList(
                "# 医生公钥清单",
                "",
                "   " + a.getPublicKeyBase64() + "  ",
                a.getPublicKeyBase64(),
                "# " + b.getPublicKeyBase64(),
                b.getPublicKeyBase64());
        List<String> keys = V2GovernanceOps.parseDoctorKeyLines(lines);
        assertEquals(2, keys.size());
        assertEquals(a.getPublicKeyBase64(), keys.get(0));
        assertEquals(b.getPublicKeyBase64(), keys.get(1));
        assertTrue(V2GovernanceOps.parseDoctorKeyLines(Arrays.asList("# only comments", "")).isEmpty());
        assertThrows(IllegalArgumentException.class,
                () -> V2GovernanceOps.parseDoctorKeyLines(Arrays.asList(a.getPublicKeyBase64(), "bad-key")));
    }

    @Test
    void ownerKeyFromHexIsDeterministicAndRejectsBadInput() {
        CryptoSuite suite = new CryptoSuite(CryptoType.ECDSA_TYPE);
        CryptoKeyPair fresh = suite.createKeyPair();
        String hex = fresh.getHexPrivateKey();
        CryptoKeyPair derived = V2GovernanceOps.ownerKeyPairFromHex(hex, new CryptoSuite(CryptoType.ECDSA_TYPE));
        assertEquals(V2GovernanceOps.normalizeAddress(fresh.getAddress()), V2GovernanceOps.normalizeAddress(derived.getAddress()));
        CryptoKeyPair derived2 = V2GovernanceOps.ownerKeyPairFromHex("0x" + hex.toUpperCase(), new CryptoSuite(CryptoType.ECDSA_TYPE));
        assertEquals(V2GovernanceOps.normalizeAddress(fresh.getAddress()), V2GovernanceOps.normalizeAddress(derived2.getAddress()));

        assertThrows(IllegalArgumentException.class, () -> V2GovernanceOps.ownerKeyPairFromHex(null, suite));
        assertThrows(IllegalArgumentException.class, () -> V2GovernanceOps.ownerKeyPairFromHex("abcd", suite));
        assertThrows(IllegalArgumentException.class, () -> V2GovernanceOps.ownerKeyPairFromHex("zz".repeat(32), suite));
        // 全零私钥不是合法 owner 私钥
        assertThrows(IllegalArgumentException.class, () -> V2GovernanceOps.ownerKeyPairFromHex("00".repeat(32), suite));
    }

    @Test
    void leakedAddressesAreNeverAcceptedAsHotAccount() {
        for (String leaked : HotAccountPem.LEGACY_LEAKED_ADDRESSES) {
            assertTrue(HotAccountPem.isLeakedAddress(leaked));
            assertThrows(RuntimeException.class, () -> HotAccountPem.requireNotLeakedAddress(leaked, "热账户"));
            assertThrows(IllegalArgumentException.class,
                    () -> V2GovernanceOps.applyGovernance(null, null, null, leaked, null));
        }
    }

    @Test
    void receiptSuccessHelpersFailClosed() {
        TransactionReceipt ok = new TransactionReceipt();
        ok.setStatus("0x0");
        assertTrue(V2GovernanceOps.isSuccessful(ok));
        V2GovernanceOps.requireSuccess(ok, "test");
        TransactionReceipt ok0 = new TransactionReceipt();
        ok0.setStatus("0");
        assertTrue(V2GovernanceOps.isSuccessful(ok0));

        TransactionReceipt failed = new TransactionReceipt();
        failed.setStatus("0x1");
        failed.setTransactionHash("0x" + "b".repeat(64));
        failed.setMessage("revert");
        assertFalse(V2GovernanceOps.isSuccessful(failed));
        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> V2GovernanceOps.requireSuccess(failed, "addSubmitter"));
        assertTrue(ex.getMessage().contains("addSubmitter"));
        assertTrue(ex.getMessage().contains("0x1"));
        assertTrue(ex.getMessage().contains("0x" + "b".repeat(64)));

        assertFalse(V2GovernanceOps.isSuccessful(null));
        TransactionReceipt noStatus = new TransactionReceipt();
        assertFalse(V2GovernanceOps.isSuccessful(noStatus));
        assertThrows(IllegalStateException.class, () -> V2GovernanceOps.requireSuccess(null, "op"));
        assertThrows(IllegalStateException.class, () -> V2GovernanceOps.requireSuccess(noStatus, "op"));
    }

    @Test
    void normalizeAddressAndHex() {
        assertEquals("0xabcdef", V2GovernanceOps.normalizeAddress("ABCDEF"));
        assertEquals("0xabcdef", V2GovernanceOps.normalizeAddress("0xABCDEF"));
        assertEquals("0xabcdef", V2GovernanceOps.normalizeAddress(" 0xabcdef "));
        assertEquals(null, V2GovernanceOps.normalizeAddress(" "));
        assertEquals("0", V2GovernanceOps.normalizeHex("0X0"));
        assertEquals("abc", V2GovernanceOps.normalizeHex("ABC"));
        assertEquals(null, V2GovernanceOps.normalizeHex(null));
    }
}
