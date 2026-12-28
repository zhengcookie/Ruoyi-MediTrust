package com.ruoyi.system.service.blockchain;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import com.ruoyi.system.domain.MedicalRecord;
import com.ruoyi.system.domain.MedicalRecordEvidence;
import com.ruoyi.system.domain.MedicalRecordVersion;
import com.ruoyi.system.service.DoctorSignatureService;
import com.ruoyi.system.service.MedicalRecordCanonicalizer;
import com.ruoyi.system.service.MedicalRecordHasher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** #123 严格验真：只用真实规范化哈希、真实签名与可控链读数覆盖每一条可信前置条件。 */
class StrictEvidenceVerifierTest {
    private static final String ADDRESS = "0x1111111111111111111111111111111111111111";
    private static final String TX = "0x" + "a".repeat(64);
    private static final String MASTER = "MediTrustDemoMasterKey_2026_32B!";

    private StrictGateway gateway;
    private DoctorSignatureService signatureService;
    private StrictEvidenceVerifier verifier;
    private MedicalRecord record;
    private MedicalRecordVersion version;
    private MedicalRecordEvidence evidence;
    private String pubKey;

    @BeforeEach
    void setUp() throws Exception {
        gateway = new StrictGateway();
        signatureService = new DoctorSignatureService();
        verifier = new StrictEvidenceVerifier(gateway, signatureService, new EvidenceReceiptProjection(), 1);
        record = new MedicalRecord();
        record.setId(100L);
        record.setPatientSysUserId(3L);
        record.setDoctorSysUserId(7L);
        record.setVersionNo(1);
        record.setStatus(MedicalRecord.STATUS_EVIDENCED);
        record.setPatientName("张三");
        record.setDoctorName("王医生");
        record.setHospitalName("市医院");
        record.setDepartment("内科");
        record.setCurrentMedicalHistory("咳嗽三天");
        record.setPastMedicalHistory("无");
        record.setRegistrationInfo("门诊");
        String snapshot = MedicalRecordCanonicalizer.canonicalJson(
                MedicalRecordHasher.canonicalFieldsForVersion(record, MedicalRecordVersion.CANONICAL_V1));
        String hash = MedicalRecordHasher.hashSnapshot(snapshot, MedicalRecordVersion.CANONICAL_V1);
        DoctorSignatureService.KeyMaterial km = signatureService.generateKeyMaterial(MASTER);
        pubKey = km.getPublicKeyBase64();
        String signature = signatureService.sign(hash, km.getPrivateKeyCipher(), MASTER);
        record.setContentHash(hash);
        version = new MedicalRecordVersion();
        version.setRecordId(100L);
        version.setVersionNo(1);
        version.setCanonicalVersion(MedicalRecordVersion.CANONICAL_V1);
        version.setSnapshot(snapshot);
        version.setContentHash(hash);
        version.setDoctorSignature(signature);
        version.setSignerPubKey(pubKey);
        evidence = new MedicalRecordEvidence();
        evidence.setRecordId(100L);
        evidence.setVersionNo(1);
        evidence.setContentHash(hash);
        evidence.setDoctorSignature(signature);
        evidence.setSignerPubKey(pubKey);
        evidence.setTxHash(TX);
        evidence.setBlockNumber("7");
        evidence.setAnchorContractAddress(ADDRESS);
        evidence.setGroupId(1);
        evidence.setStatus(MedicalRecordEvidence.STATUS_EVIDENCED);
        EvidenceOnChainReceipt onChain = new EvidenceOnChainReceipt();
        onChain.setStatus(MedicalRecordEvidence.STATUS_EVIDENCED);
        onChain.setContentHash(hash);
        onChain.setDoctorSignature(signature);
        onChain.setSignerPubKey(pubKey);
        onChain.setTxHash(TX);
        onChain.setBlockNumber("7");
        onChain.setContractAddress(ADDRESS);
        onChain.setEvidenceTime(1710000007L);
        gateway.evidenceOnChain = onChain;
        ChainTransactionReceipt receipt = new ChainTransactionReceipt();
        receipt.setTxHash(TX);
        receipt.setStatus("0x0");
        receipt.setTo(ADDRESS);
        receipt.setBlockNumber("0x7");
        gateway.txReceipt = receipt;
    }

    private JSONObject verify() {
        return verifier.verify(record, version, evidence, MedicalRecordVersion.CANONICAL_V1);
    }

    private static boolean hasCode(JSONObject out, String code) {
        JSONArray codes = out.getJSONArray("reasonCodes");
        return codes != null && codes.contains(code);
    }

    private static void assertNotTrusted(JSONObject out, String code) {
        assertEquals("MISMATCH", out.getString("verificationStatus"), out.toJSONString());
        assertFalse(out.getBooleanValue("trusted"));
        assertNotNull(out.getJSONArray("reasonCodes"));
        assertTrue(hasCode(out, code), "missing " + code + ": " + out.toJSONString());
    }

    @Test
    @DisplayName("AC 可信：规范化重算、真实签名、指定锚定合约的哈希/签名/公钥及原始交易回执全过")
    void allIndependentChecksPassOnlyThenTrusted() {
        JSONObject out = verify();
        assertEquals("TRUSTED", out.getString("verificationStatus"), out.toJSONString());
        assertTrue(out.getBooleanValue("trusted"));
        assertTrue(out.getBooleanValue("hashMatch"));
        assertTrue(out.getBooleanValue("signatureValid"));
        assertTrue(out.getBooleanValue("chainReceipt"));
        assertTrue(out.getBooleanValue("pubKeyChainMatch"));
        assertTrue(out.getBooleanValue("txReceiptVerified"));
        assertTrue(out.getJSONArray("reasonCodes").isEmpty(), out.toJSONString());
        assertEquals(ADDRESS, gateway.lastEvidenceAddress);
        assertEquals(Integer.valueOf(1), gateway.lastEvidenceGroup);
        assertEquals(TX, gateway.lastReceiptTx);
        assertEquals("EVIDENCED", out.getString("chainStatus"));
    }

    @Test
    @DisplayName("AC1：链上签名为空不可信；链上非空签名与本地不同同样不可信")
    void emptyAndDifferentChainSignatureFail() {
        gateway.evidenceOnChain.setDoctorSignature("");
        JSONObject empty = verify();
        assertNotTrusted(empty, "CHAIN_SIGNATURE_EMPTY");
        assertFalse(empty.getBooleanValue("chainReceipt"));

        gateway.evidenceOnChain.setDoctorSignature("QkFEU0lHTkFUVVJF");
        JSONObject different = verify();
        assertNotTrusted(different, "CHAIN_SIGNATURE_MISMATCH");
        assertFalse(different.getBooleanValue("chainReceipt"));
    }

    @Test
    @DisplayName("AC1：链上公钥与本地版本固化公钥不同或为空，回执不通过且公钥一致项单独为 false")
    void chainPubKeyMismatchAndEmptyFail() {
        gateway.evidenceOnChain.setSignerPubKey("OTHER_KEY");
        JSONObject mismatch = verify();
        assertNotTrusted(mismatch, "CHAIN_PUBKEY_MISMATCH");
        assertFalse(mismatch.getBooleanValue("chainReceipt"));
        assertFalse(mismatch.getBooleanValue("pubKeyChainMatch"));

        gateway.evidenceOnChain.setSignerPubKey(null);
        JSONObject empty = verify();
        assertNotTrusted(empty, "CHAIN_PUBKEY_EMPTY");
        assertFalse(empty.getBooleanValue("pubKeyChainMatch"));
    }

    @Test
    @DisplayName("AC1：链上哈希不匹配或为空，即使签名/公钥未动也不能判可信")
    void chainHashMismatchAndEmptyFail() {
        gateway.evidenceOnChain.setContentHash("0xDEADBEEF");
        JSONObject mismatch = verify();
        assertNotTrusted(mismatch, "CHAIN_HASH_MISMATCH");
        assertFalse(mismatch.getBooleanValue("chainReceipt"));
        assertTrue(mismatch.getBooleanValue("pubKeyChainMatch"));
        gateway.evidenceOnChain.setContentHash("  ");
        JSONObject empty = verify();
        assertNotTrusted(empty, "CHAIN_HASH_EMPTY");
        assertFalse(empty.getBooleanValue("chainReceipt"));
    }

    @Test
    @DisplayName("AC2：交易回执缺失、status 为空/非零/非十六进制、to 不符、区块不符均不通过")
    void badReceiptsFailWithSpecificReasons() {
        gateway.txReceipt = null;
        JSONObject missing = verify();
        assertNotTrusted(missing, "TX_RECEIPT_MISSING");
        assertFalse(missing.getBooleanValue("txReceiptVerified"));
        assertTrue(missing.getBooleanValue("chainReceipt"));
        gateway.txReceipt = receipt("0x0", ADDRESS, "7");

        gateway.txReceipt.setStatus(null);
        JSONObject noStatus = verify();
        assertNotTrusted(noStatus, "TX_RECEIPT_STATUS_MISSING");
        assertFalse(noStatus.getBooleanValue("txReceiptVerified"));

        gateway.txReceipt.setStatus("0x1");
        assertNotTrusted(verify(), "TX_RECEIPT_FAILED");
        assertFalse(verify().getBooleanValue("txReceiptVerified"));

        gateway.txReceipt.setStatus("success");
        assertNotTrusted(verify(), "TX_RECEIPT_STATUS_INVALID");
        gateway.txReceipt.setStatus("0x00");
        assertTrue(verify().getBooleanValue("txReceiptVerified"), "十六进制解析为 0 的成功态");

        gateway.txReceipt.setTo("0x2222222222222222222222222222222222222222");
        JSONObject wrongTo = verify();
        assertNotTrusted(wrongTo, "TX_RECEIPT_TO_MISMATCH");
        assertFalse(wrongTo.getBooleanValue("txReceiptVerified"));
        gateway.txReceipt.setTo(ADDRESS);

        gateway.txReceipt.setBlockNumber("0x8");
        JSONObject wrongBlock = verify();
        assertNotTrusted(wrongBlock, "TX_RECEIPT_BLOCK_MISMATCH");
        assertFalse(wrongBlock.getBooleanValue("txReceiptVerified"));
    }

    private ChainTransactionReceipt receipt(String status, String to, String block) {
        ChainTransactionReceipt r = new ChainTransactionReceipt();
        r.setTxHash(TX);
        r.setStatus(status);
        r.setTo(to);
        r.setBlockNumber(block);
        return r;
    }

    @Test
    @DisplayName("AC2：交易哈希必须为 0x 加恰好 64 位 hex，否则不查回执直接判不通过")
    void malformedTxHashesNeverPass() {
        for (String bad : new String[]{"abc", "0x" + "a".repeat(63), "0x" + "a".repeat(65), "0x" + "g".repeat(64)}) {
            evidence.setTxHash(bad);
            int before = gateway.receiptQueries;
            JSONObject out = verify();
            assertNotTrusted(out, "TX_HASH_INVALID");
            assertFalse(out.getBooleanValue("txReceiptVerified"));
            assertEquals(before, gateway.receiptQueries, bad);
        }
        evidence.setTxHash(null);
        JSONObject missing = verify();
        assertNotTrusted(missing, "TX_HASH_MISSING");
    }

    @Test
    @DisplayName("AC3：链节点超时仅得 CHAIN_UNAVAILABLE + trusted=false，不误报篡改")
    void timeoutOnChainEvidenceIsUnavailableNotMismatch() {
        gateway.evidenceError = new SocketTimeoutException("read timed out");
        JSONObject out = verify();
        assertEquals("CHAIN_UNAVAILABLE", out.getString("verificationStatus"));
        assertFalse(out.getBooleanValue("trusted"));
        assertEquals(1, out.getJSONArray("reasonCodes").size(), out.toJSONString());
        assertTrue(hasCode(out, "CHAIN_UNAVAILABLE"));
        assertTrue(out.getBooleanValue("hashMatch"));
        assertTrue(out.getBooleanValue("signatureValid"));
        assertFalse(out.getBooleanValue("chainReceipt"));
        assertTrue(out.getString("chainError").contains("read timed out"));
    }

    @Test
    @DisplayName("AC3：交易回执查询连接异常同样归为 CHAIN_UNAVAILABLE；已有确定不符时仍归 MISMATCH")
    void connectionErrorOnReceiptIsUnavailableUnlessDeterministicMismatchExists() {
        gateway.receiptError = new ConnectException("connection refused");
        JSONObject out = verify();
        assertEquals("CHAIN_UNAVAILABLE", out.getString("verificationStatus"));
        assertFalse(out.getBooleanValue("trusted"));
        assertTrue(hasCode(out, "CHAIN_UNAVAILABLE"));
        assertTrue(out.getBooleanValue("chainReceipt"));
        assertFalse(out.getBooleanValue("txReceiptVerified"));

        gateway.evidenceOnChain.setContentHash("0xDEADBEEF");
        JSONObject mixed = verify();
        assertEquals("MISMATCH", mixed.getString("verificationStatus"));
        assertFalse(mixed.getBooleanValue("trusted"));
        assertTrue(hasCode(mixed, "CHAIN_HASH_MISMATCH"));
        assertTrue(hasCode(mixed, "CHAIN_UNAVAILABLE"));
    }

    @Test
    @DisplayName("本地证据签名与版本签名同时非空却不同：判冲突且不通过验签")
    void conflictingSignaturesFailEvenIfVersionSignatureAloneIsValid() {
        evidence.setDoctorSignature("QkFEU0lHTkFUVVJF");
        JSONObject out = verify();
        assertNotTrusted(out, "SIGNATURE_CONFLICT");
        assertTrue(hasCode(out, "SIGNATURE_INVALID"));
        assertFalse(out.getBooleanValue("signatureValid"));
        assertTrue(out.getBooleanValue("hashMatch"));
    }

    @Test
    @DisplayName("重算哈希与签署哈希不符、病历内容被改、固化公钥验签失败都不得可信")
    void localTamperNeverTrusted() throws Exception {
        record.setCurrentMedicalHistory("被篡改的主诉");
        JSONObject changed = verify();
        assertNotTrusted(changed, "RECORD_CONTENT_MISMATCH");
        assertFalse(changed.getBooleanValue("hashMatch"));
        assertFalse(changed.getBooleanValue("trusted"));

        setUp();
        version.setContentHash("0xDEADBEEF");
        JSONObject versionChanged = verify();
        assertNotTrusted(versionChanged, "VERSION_HASH_MISMATCH");
        assertFalse(versionChanged.getBooleanValue("hashMatch"));
        assertTrue(versionChanged.getBooleanValue("signatureValid"), "签名对象是快照哈希，不随版本哈希列漂移");
        assertFalse(versionChanged.getBooleanValue("trusted"));

        setUp();
        version.setSignerPubKey(signatureService.generateKeyMaterial(MASTER).getPublicKeyBase64());
        JSONObject wrongKey = verify();
        assertNotTrusted(wrongKey, "SIGNATURE_INVALID");
        assertFalse(wrongKey.getBooleanValue("signatureValid"));
    }

    @Test
    @DisplayName("AC4：验真模块没有布尔放宽开关或请求参数入口")
    void noRelaxToggleInVerifierSurface() {
        for (Field field : StrictEvidenceVerifier.class.getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers())) continue;
            assertNotEquals(boolean.class, field.getType(), field.getName());
            assertNotEquals(Boolean.class, field.getType(), field.getName());
        }
        List<String> signatures = new ArrayList<>();
        for (Method method : StrictEvidenceVerifier.class.getDeclaredMethods()) {
            if (Modifier.isPublic(method.getModifiers()) && !method.isSynthetic()) signatures.add(method.getName());
        }
        assertEquals(List.of("verify"), signatures, "只暴露固定四条入参的严格验真，无宽松变体");
        Method verify = StrictEvidenceVerifier.class.getDeclaredMethods()[0];
        for (Method method : StrictEvidenceVerifier.class.getDeclaredMethods()) {
            if (method.getName().equals("verify")) verify = method;
        }
        assertEquals(List.of(MedicalRecord.class, MedicalRecordVersion.class, MedicalRecordEvidence.class, int.class),
                List.of(verify.getParameterTypes()));
    }

    @Test
    @DisplayName("#118 US7：病历升到 v2 后 v1 历史版本快照独立验真仍可信，不被主表最新哈希误杀；快照篡改仍拒")
    void historicalVersionTrustedIndependentlyOfCurrentRecordHash() {
        // 模拟病历已升版到 v2：主表 contentHash 与快照都是 v2 内容，而待验的是 v1 version 快照
        record.setVersionNo(2);
        record.setCurrentMedicalHistory("高热五天，已复诊");
        String v2Snapshot = MedicalRecordCanonicalizer.canonicalJson(
                MedicalRecordHasher.canonicalFieldsForVersion(record, MedicalRecordVersion.CANONICAL_V1));
        record.setContentHash(MedicalRecordHasher.hashSnapshot(v2Snapshot, MedicalRecordVersion.CANONICAL_V1));

        JSONObject out = verify();
        assertTrue(out.getBooleanValue("trusted"), "历史版本应基于自身快照独立验真: " + out.toJSONString());
        assertEquals(Integer.valueOf(1), out.getInteger("versionNo"));
        assertTrue(out.getBooleanValue("hashMatch"));

        // 快照自身被篡改仍必须失败
        version.setContentHash("0000000000000000000000000000000000000000000000000000000000000000");
        assertFalse(verify().getBooleanValue("trusted"), "历史快照哈希被篡改必须判不可信");
    }

    /** 可控链读数：只记录验真实际查询的群组、合约与交易，不替验真作任何结论。 */
    private static class StrictGateway implements BlockchainEvidenceGateway {
        private EvidenceOnChainReceipt evidenceOnChain;
        private ChainTransactionReceipt txReceipt;
        private Exception evidenceError;
        private Exception receiptError;
        private String lastEvidenceAddress;
        private Integer lastEvidenceGroup;
        private String lastReceiptTx;
        private int receiptQueries;

        @Override public EvidenceOnChainReceipt storeEvidence(EvidenceStoreCommand command) { throw new UnsupportedOperationException(); }
        @Override public EvidenceOnChainReceipt queryEvidence(Long recordId, Integer versionNo, String contentHash) { throw new AssertionError("必须带显式锚定地址查询"); }
        @Override public EvidenceOnChainReceipt queryEvidenceAt(Integer groupId, String contractAddress, Long recordId, Integer versionNo, String contentHash) {
            lastEvidenceGroup = groupId;
            lastEvidenceAddress = contractAddress;
            if (evidenceError != null) throw new RuntimeException(evidenceError);
            return evidenceOnChain;
        }
        @Override public ChainTransactionReceipt queryTransactionReceipt(String txHash) throws Exception {
            receiptQueries++;
            lastReceiptTx = txHash;
            if (receiptError != null) throw receiptError;
            return txReceipt;
        }
    }
}
