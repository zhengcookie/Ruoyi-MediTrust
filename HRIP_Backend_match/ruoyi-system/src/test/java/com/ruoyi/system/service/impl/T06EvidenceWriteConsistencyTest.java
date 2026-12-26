package com.ruoyi.system.service.impl;

import com.alibaba.fastjson2.JSONObject;
import com.ruoyi.system.domain.MedicalActor;
import com.ruoyi.system.domain.MedicalRecord;
import com.ruoyi.system.domain.MedicalRecordEvidence;
import com.ruoyi.system.domain.MedicalRecordVersion;
import com.ruoyi.system.domain.MedicalUserProfile;
import com.ruoyi.system.mapper.MedicalRecordAuthorizationMapper;
import com.ruoyi.system.mapper.MedicalRecordEvidenceMapper;
import com.ruoyi.system.mapper.MedicalRecordMapper;
import com.ruoyi.system.mapper.MedicalRecordVersionMapper;
import com.ruoyi.system.mapper.MedicalUserProfileMapper;
import com.ruoyi.system.service.DoctorSignatureService;
import com.ruoyi.system.service.MedicalActorResolver;
import com.ruoyi.system.service.MedicalAuditService;
import com.ruoyi.system.service.MedicalRecordEvidenceService;
import com.ruoyi.system.service.blockchain.EvidenceOnChainReceipt;
import com.ruoyi.system.service.blockchain.EvidenceReceiptProjection;
import com.ruoyi.system.service.blockchain.EvidenceStoreCommand;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.sql.Timestamp;
import java.util.Date;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;

/** #124：写前本地自检、写后按目标合约回读、回执严格状态与恢复冲突，全部走主业务接缝。 */
@ExtendWith(MockitoExtension.class)
class T06EvidenceWriteConsistencyTest {
    @Mock private MedicalRecordMapper medicalRecordMapper;
    @Mock private MedicalRecordVersionMapper versionMapper;
    @Mock private MedicalRecordEvidenceMapper evidenceMapper;
    @Mock private MedicalUserProfileMapper profileMapper;
    @Mock private MedicalActorResolver actorResolver;
    @Mock private MedicalAuditService auditService;
    @Mock private MedicalRecordAuthorizationMapper authorizationMapper;

    private static final String MASTER_KEY = "0123456789abcdef0123456789abcdef";
    private FakeBlockchainEvidenceGateway gateway;
    private DoctorSignatureService signatureService;
    private MedicalRecordEvidenceService svc;
    private MedicalRecord record;
    private MedicalRecordVersion version;
    private MedicalRecordEvidence stored;
    private MedicalUserProfile doctorProfile;

    @BeforeEach
    void setUp() throws Exception {
        gateway = new FakeBlockchainEvidenceGateway();
        signatureService = new DoctorSignatureService();
        svc = new MedicalRecordEvidenceService();
        inject("medicalRecordMapper", medicalRecordMapper);
        inject("versionMapper", versionMapper);
        inject("evidenceMapper", evidenceMapper);
        inject("profileMapper", profileMapper);
        inject("actorResolver", actorResolver);
        inject("auditService", auditService);
        inject("authorizationMapper", authorizationMapper);
        inject("gateway", gateway);
        inject("signatureService", signatureService);
        inject("signMasterKey", MASTER_KEY);
        inject("receiptProjection", new EvidenceReceiptProjection());

        MedicalActor actor = new MedicalActor();
        actor.setMedicalRole("doctor");
        actor.setSysUserId(7L);
        actor.setInfoId(7L);
        actor.setRealName("王医生");
        lenient().when(actorResolver.current()).thenReturn(actor);
        doctorProfile = new MedicalUserProfile();
        doctorProfile.setSysUserId(7L);
        doctorProfile.setInfoId(7L);
        doctorProfile.setMedicalRole("doctor");
        DoctorSignatureService.KeyMaterial km = signatureService.generateKeyMaterial(MASTER_KEY);
        doctorProfile.setSignPubKey(km.getPublicKeyBase64());
        doctorProfile.setSignPrivKeyCipher(km.getPrivateKeyCipher());
        lenient().when(profileMapper.selectByInfoId(7L)).thenReturn(doctorProfile);

        record = new MedicalRecord();
        record.setId(100L);
        record.setPatientId(3L);
        record.setPatientSysUserId(3L);
        record.setDoctorId(7L);
        record.setDoctorSysUserId(7L);
        record.setStatus(MedicalRecord.STATUS_COMPLETED);
        record.setVersionNo(1);
        record.setPatientName("张三");
        record.setDoctorName("王医生");
        record.setHospitalName("市医院");
        record.setDepartment("内科");
        record.setCurrentMedicalHistory("咳嗽三天");
        record.setPastMedicalHistory("无");
        record.setRegistrationInfo("门诊");
        record.setCreatedAt(new Timestamp(new Date().getTime()));
        version = new MedicalRecordVersion();
        version.setRecordId(100L);
        version.setVersionNo(1);
        lenient().when(medicalRecordMapper.selectMedicalRecordById(100L)).thenReturn(record);
        lenient().when(versionMapper.selectByRecordAndVersion(100L, 1)).thenReturn(version);
        lenient().when(evidenceMapper.selectByRecordAndVersion(anyLong(), anyInt())).thenAnswer(inv -> stored);
        lenient().when(medicalRecordMapper.updateStatus(anyLong(), anyString(), anyInt(), any(), anyString())).thenAnswer(inv -> {
            record.setStatus(inv.getArgument(1));
            record.setContentHash(inv.getArgument(3));
            return 1;
        });
        lenient().when(versionMapper.updateContentHashAndSignature(anyLong(), anyInt(), anyString(), anyString())).thenAnswer(inv -> {
            version.setContentHash(inv.getArgument(2));
            version.setDoctorSignature(inv.getArgument(3));
            return 1;
        });
        lenient().when(versionMapper.updateSignerPubKey(anyLong(), anyInt(), anyString())).thenAnswer(inv -> {
            version.setSignerPubKey(inv.getArgument(2));
            return 1;
        });
        lenient().when(versionMapper.updateSnapshot(anyLong(), anyInt(), anyString())).thenAnswer(inv -> {
            version.setSnapshot(inv.getArgument(2));
            return 1;
        });
        lenient().when(evidenceMapper.insertEvidence(any(MedicalRecordEvidence.class))).thenAnswer(inv -> {
            stored = inv.getArgument(0);
            return 1;
        });
        lenient().when(evidenceMapper.updateEvidence(any(MedicalRecordEvidence.class))).thenAnswer(inv -> {
            stored = inv.getArgument(0);
            return 1;
        });
        assertEquals(200, svc.signRecord(100L).getIntValue("code"));
    }

    private void inject(String name, Object value) throws Exception {
        java.lang.reflect.Field f = MedicalRecordEvidenceService.class.getDeclaredField(name);
        f.setAccessible(true);
        f.set(svc, value);
    }

    private static void assertRejected(JSONObject out, String code, boolean retryable) {
        assertEquals(400, out.getIntValue("code"), out.toJSONString());
        assertEquals(code, out.getString("failCode"), out.toJSONString());
        assertEquals(retryable, out.getBooleanValue("retryable"), out.toJSONString());
    }

    @Test
    @DisplayName("空签名抢占：版本签名为空时拒绝存证，不回退旧行签名、不调用网关")
    void missingVersionSignatureNeverCallsGateway() {
        String original = stored.getDoctorSignature();
        version.setDoctorSignature("");
        JSONObject out = svc.evidenceRecord(100L);
        assertRejected(out, "LOCAL_SIGNATURE_MISSING", false);
        assertEquals(0, gateway.storeCalls());
        assertEquals(0, gateway.queryCalls(), "写前自检失败不应先查链或写链");
        assertEquals(MedicalRecord.STATUS_SIGNED, record.getStatus());
        assertEquals(original, stored.getDoctorSignature());
    }

    @Test
    @DisplayName("本地验签失败：签名被篡改时直接拒绝，不可重试且不调用网关")
    void invalidVersionSignatureNeverCallsGateway() {
        String original = version.getDoctorSignature();
        char last = original.charAt(original.length() - 1);
        version.setDoctorSignature(original.substring(0, original.length() - 1) + (last == 'A' ? 'B' : 'A'));
        JSONObject out = svc.evidenceRecord(100L);
        assertRejected(out, "LOCAL_SIGNATURE_INVALID", false);
        assertEquals(0, gateway.storeCalls());
        assertEquals(0, gateway.queryCalls());
        assertEquals(MedicalRecord.STATUS_SIGNED, record.getStatus());
    }

    @Test
    @DisplayName("本地内容自检：签署后病历正文被改动时拒绝存证，不拿旧签名上链")
    void changedContentNeverCallsGateway() {
        record.setCurrentMedicalHistory("被篡改的病史");
        JSONObject out = svc.evidenceRecord(100L);
        assertRejected(out, "LOCAL_HASH_MISMATCH", false);
        assertEquals(0, gateway.storeCalls());
        assertEquals(0, gateway.queryCalls());
    }

    @Test
    @DisplayName("#126：回执状态空值属于结果未知，落 PENDING retryable=true（绝不确定为 EVIDENCED），交给对账先查链")
    void nullReceiptStatusNeverEvidenced() {
        gateway.setStoreReceiptStatus(null);
        JSONObject out = svc.evidenceRecord(100L);
        assertRejected(out, "RECEIPT_STATUS_MISSING", true);
        assertEquals(MedicalRecordEvidence.STATUS_PENDING, stored.getStatus());
        assertEquals(Boolean.TRUE, stored.getRetryable());
        assertEquals("RECEIPT_STATUS_MISSING", stored.getFailCode());
        assertNull(stored.getTxHash());
        assertNull(stored.getBlockNumber());
        assertEquals(MedicalRecord.STATUS_SIGNED, record.getStatus());
        assertEquals(1, gateway.storeCalls());
    }

    @Test
    @DisplayName("回执非 0：网关回执 status 非成功值时落 FAILED，不可重试")
    void nonZeroReceiptStatusNeverEvidenced() {
        gateway.setStoreReceiptStatus("0x1");
        JSONObject out = svc.evidenceRecord(100L);
        assertRejected(out, "RECEIPT_REVERT", false);
        assertEquals(MedicalRecordEvidence.STATUS_FAILED, stored.getStatus());
        assertEquals("RECEIPT_REVERT", stored.getFailCode());
        assertEquals(MedicalRecord.STATUS_SIGNED, record.getStatus());
    }

    @Test
    @DisplayName("回读一致成功：目标合约回读三要素一致才 EVIDENCED，并写入真实交易回执")
    void readbackConsistentSuccess() throws Exception {
        JSONObject out = svc.evidenceRecord(100L);
        assertEquals(200, out.getIntValue("code"), out.toJSONString());
        assertEquals(MedicalRecordEvidence.STATUS_EVIDENCED, stored.getStatus());
        assertNull(stored.getFailCode());
        assertTrue(stored.isRealChainReceipt());
        assertNotNull(stored.getTxHash());
        assertNotNull(stored.getBlockNumber());
        EvidenceOnChainReceipt chain = gateway.queryEvidenceAt(stored.getContractAddress(), 100L, 1, stored.getContentHash());
        assertEquals(chain.getContentHash(), stored.getContentHash());
        assertEquals(chain.getDoctorSignature(), stored.getDoctorSignature());
        assertEquals(chain.getSignerPubKey(), stored.getSignerPubKey());
        assertTrue(gateway.queryCalls() >= 2, "写入前恢复查询 + 写入后目标合约回读");
        assertTrue(svc.verifyRecord(100L).getBooleanValue("trusted"));
    }

    private static class TamperingReadbackGateway extends FakeBlockchainEvidenceGateway {
        private final String field;
        TamperingReadbackGateway(String field) { this.field = field; }
        @Override
        public EvidenceOnChainReceipt queryEvidenceAt(String contractAddress, Long recordId, Integer versionNo, String contentHash) {
            EvidenceOnChainReceipt out = super.queryEvidenceAt(contractAddress, recordId, versionNo, contentHash);
            if (storeCalls() > 0 && STATUS_EVIDENCED.equals(out.getStatus())) {
                if ("contentHash".equals(field)) out.setContentHash("0xTAMPERED");
                if ("doctorSignature".equals(field)) out.setDoctorSignature("");
                if ("differentSignature".equals(field)) out.setDoctorSignature("MEUCIQDifferentNonEmptyChainSignature");
                if ("signerPubKey".equals(field)) out.setSignerPubKey("0xTAMPERED_PUBKEY");
            }
            return out;
        }
    }

    private void assertReadbackConflict(String field) throws Exception {
        TamperingReadbackGateway tampered = new TamperingReadbackGateway(field);
        gateway = tampered;
        inject("gateway", tampered);
        String originalSig = version.getDoctorSignature();
        String originalKey = version.getSignerPubKey();
        String hash = version.getContentHash();
        JSONObject out = svc.evidenceRecord(100L);
        assertRejected(out, "CHAIN_STATE_CONFLICT", false);
        assertEquals(1, tampered.storeCalls());
        assertEquals(MedicalRecordEvidence.STATUS_FAILED, stored.getStatus());
        assertEquals("CHAIN_STATE_CONFLICT", stored.getFailCode());
        assertEquals(originalSig, stored.getDoctorSignature(), "不能用篡改的链上签名覆盖本地原签名");
        assertEquals(originalKey, stored.getSignerPubKey(), "不能用篡改的链上公钥覆盖本地原公钥");
        assertEquals(hash, stored.getContentHash());
        assertNull(stored.getTxHash());
        assertNull(stored.getBlockNumber());
        assertNull(stored.getContractAddress());
        assertEquals(MedicalRecord.STATUS_SIGNED, record.getStatus());
        assertFalse(stored.isRealChainReceipt());
    }

    @Test
    void readbackHashMismatchIsConflict() throws Exception { assertReadbackConflict("contentHash"); }
    @Test
    void readbackSignatureEmptyOrTamperedIsConflict() throws Exception { assertReadbackConflict("doctorSignature"); }
    @Test
    void readbackDifferentNonEmptySignatureIsConflict() throws Exception { assertReadbackConflict("differentSignature"); }
    @Test
    void readbackPubkeyTamperedIsConflict() throws Exception { assertReadbackConflict("signerPubKey"); }

    @Test
    @DisplayName("恢复冲突：链上签名/公钥/哈希与版本快照不一致时报告冲突失败码，保留本地数据且不发交易")
    void recoveryConflictKeepsLocalAndDoesNotWrite() throws Exception {
        EvidenceStoreCommand cmd = new EvidenceStoreCommand();
        cmd.setRecordId(100L);
        cmd.setVersionNo(1);
        cmd.setContentHash(version.getContentHash());
        cmd.setDoctorSignature(version.getDoctorSignature());
        cmd.setSignerPubKey(version.getSignerPubKey());
        cmd.setOperatorId(7L);
        // 预写与恢复必须走同一个链上双倍，否则新 fake 查不到预写记录，测到的是「写后冲突」而非「恢复冲突」。
        TamperingReadbackGateway tampered = new TamperingReadbackGateway("doctorSignature");
        tampered.storeEvidence(cmd);
        stored = null;
        record.setStatus(MedicalRecord.STATUS_SIGNED);
        gateway = tampered;
        inject("gateway", tampered);
        JSONObject out = svc.evidenceRecord(100L);
        assertRejected(out, "CHAIN_STATE_CONFLICT", false);
        assertTrue(out.getString("msg").contains("冲突"), out.toJSONString());
        assertNull(stored, "恢复冲突不得补登或新建本地回执");
        assertEquals(1, tampered.storeCalls(), "恢复冲突不得重发交易");
        assertEquals(MedicalRecord.STATUS_SIGNED, record.getStatus());
    }

    @Test
    @DisplayName("恢复冲突：已有本地行标为冲突失败并保留本地三要素和已固化版本，不补登链上回执")
    void recoveryConflictMarksExistingRowFailedAndKeepsLocalTriple() throws Exception {
        EvidenceStoreCommand cmd = new EvidenceStoreCommand();
        cmd.setRecordId(100L);
        cmd.setVersionNo(1);
        cmd.setContentHash(version.getContentHash());
        cmd.setDoctorSignature(version.getDoctorSignature());
        cmd.setSignerPubKey(version.getSignerPubKey());
        cmd.setOperatorId(7L);
        TamperingReadbackGateway tampered = new TamperingReadbackGateway("differentSignature");
        tampered.storeEvidence(cmd);
        inject("gateway", tampered);
        String originalSig = stored.getDoctorSignature();
        String originalKey = stored.getSignerPubKey();
        String originalHash = stored.getContentHash();

        JSONObject out = svc.evidenceRecord(100L);

        assertRejected(out, "CHAIN_STATE_CONFLICT", false);
        assertEquals(1, tampered.storeCalls(), "恢复冲突不得重发交易");
        assertEquals(MedicalRecordEvidence.STATUS_FAILED, stored.getStatus());
        assertEquals("CHAIN_STATE_CONFLICT", stored.getFailCode());
        assertTrue(stored.getFailReason().contains("冲突"), stored.getFailReason());
        assertEquals(originalSig, stored.getDoctorSignature(), "不得用不同链上签名覆盖本地原签名");
        assertEquals(originalKey, stored.getSignerPubKey(), "不得用不同链上公钥覆盖本地原公钥");
        assertEquals(originalHash, stored.getContentHash());
        assertEquals(version.getDoctorSignature(), stored.getDoctorSignature());
        assertEquals(version.getSignerPubKey(), stored.getSignerPubKey());
        assertEquals(version.getContentHash(), stored.getContentHash());
        assertNull(stored.getTxHash(), "冲突失败不能补登被篡改记录的交易哈希");
        assertNull(stored.getBlockNumber(), "冲突失败不能补登链上区块高度");
        assertFalse(stored.isRealChainReceipt());
        assertEquals(MedicalRecord.STATUS_SIGNED, record.getStatus());
    }
}