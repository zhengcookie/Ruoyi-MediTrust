package com.ruoyi.system.service.impl;

import com.ruoyi.system.domain.MedicalActor;
import com.ruoyi.system.service.MedicalActorResolver;
import com.alibaba.fastjson2.JSONObject;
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
import com.ruoyi.system.service.MedicalAuditService;
import com.ruoyi.system.service.MedicalRecordEvidenceService;
import com.ruoyi.system.service.MedicalRecordHasher;
import com.ruoyi.system.service.blockchain.EvidenceStoreCommand;
import com.ruoyi.system.service.blockchain.EvidenceReceiptProjection;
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
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * T3 缝 S3：签名 + 存证 + 验真（唯一链边界 = BlockchainEvidenceGateway，测试里用内存 fake）。
 *
 * <p>这些断言锁住三件不能退让的事：
 * 一个版本只上链一次；验真必须问链而不是只信本地库；已上链的版本不能再改签名。
 */
@ExtendWith(MockitoExtension.class)
class T3EvidenceFlowTest {

    @Mock private MedicalRecordMapper medicalRecordMapper;
    @Mock private MedicalRecordVersionMapper versionMapper;
    @Mock private MedicalRecordEvidenceMapper evidenceMapper;
    @Mock private MedicalUserProfileMapper profileMapper;
    @Mock private MedicalActorResolver actorResolver;
    @Mock private MedicalAuditService auditService;
    @Mock private MedicalRecordAuthorizationMapper authorizationMapper;

    private FakeBlockchainEvidenceGateway gateway;
    private DoctorSignatureService signatureService;
    private MedicalRecordEvidenceService svc;
    private final String masterKey = "0123456789abcdef0123456789abcdef";

    /** 假库里当前那一行存证（service 每次都会重新查库，所以这里跟着状态走） */
    private MedicalRecordEvidence stored;
    /** 假库里当前版本的快照 */
    private MedicalRecordVersion storedVersion;
    /** 假库里当前病历 */
    private MedicalRecord storedRecord;

    @BeforeEach
    void setUp() throws Exception {
        gateway = new FakeBlockchainEvidenceGateway();
        signatureService = new DoctorSignatureService();
        svc = new MedicalRecordEvidenceService();
        set("medicalRecordMapper", medicalRecordMapper);
        set("versionMapper", versionMapper);
        set("evidenceMapper", evidenceMapper);
        set("profileMapper", profileMapper);
        set("actorResolver", actorResolver);
        set("auditService", auditService);
        set("authorizationMapper", authorizationMapper);
        set("gateway", gateway);
        set("signatureService", signatureService);
        set("signMasterKey", masterKey);
        set("receiptProjection", new EvidenceReceiptProjection());

        lenient().when(medicalRecordMapper.selectMedicalRecordById(anyLong()))
                .thenAnswer(inv -> storedRecord != null && storedRecord.getId().equals(inv.getArgument(0))
                        ? storedRecord : null);
        lenient().when(evidenceMapper.selectByRecordAndVersion(anyLong(), anyInt()))
                .thenAnswer(inv -> stored);
        lenient().when(versionMapper.selectByRecordAndVersion(anyLong(), anyInt()))
                .thenAnswer(inv -> storedVersion);
        lenient().when(medicalRecordMapper.updateStatus(anyLong(), anyString(), anyInt(), any(), anyString()))
                .thenAnswer(inv -> {
                    if (storedRecord != null) {
                        storedRecord.setStatus(inv.getArgument(1));
                        storedRecord.setVersionNo(inv.getArgument(2));
                        storedRecord.setContentHash(inv.getArgument(3));
                    }
                    return 1;
                });
        lenient().when(versionMapper.updateContentHashAndSignature(anyLong(), anyInt(), anyString(), anyString()))
                .thenAnswer(inv -> {
                    if (storedVersion != null) {
                        storedVersion.setContentHash(inv.getArgument(2));
                        storedVersion.setDoctorSignature(inv.getArgument(3));
                    }
                    return 1;
                });
        lenient().when(versionMapper.updateSignerPubKey(anyLong(), anyInt(), anyString()))
                .thenAnswer(inv -> {
                    if (storedVersion != null) {
                        storedVersion.setSignerPubKey(inv.getArgument(2));
                    }
                    return 1;
                });
        lenient().when(versionMapper.updateSnapshot(anyLong(), anyInt(), anyString()))
                .thenAnswer(inv -> {
                    if (storedVersion != null) {
                        storedVersion.setSnapshot(inv.getArgument(2));
                    }
                    return 1;
                });
        lenient().when(evidenceMapper.insertEvidence(any(MedicalRecordEvidence.class)))
                .thenAnswer(inv -> {
                    stored = inv.getArgument(0);
                    return 1;
                });
        lenient().when(evidenceMapper.updateEvidence(any(MedicalRecordEvidence.class)))
                .thenAnswer(inv -> {
                    stored = inv.getArgument(0);
                    return 1;
                });
    }

    private void set(String name, Object value) throws Exception {
        java.lang.reflect.Field f = MedicalRecordEvidenceService.class.getDeclaredField(name);
        f.setAccessible(true);
        f.set(svc, value);
    }

    private MedicalUserProfile doctor(long infoId) throws Exception {
        MedicalUserProfile p = new MedicalUserProfile();
        p.setSysUserId(infoId);
        p.setInfoId(infoId);
        p.setMedicalRole("doctor");
        p.setRealName("王医生");
        p.setStatus("0");
        DoctorSignatureService.KeyMaterial km = signatureService.generateKeyMaterial(masterKey);
        p.setSignPubKey(km.getPublicKeyBase64());
        p.setSignPrivKeyCipher(km.getPrivateKeyCipher());
        return p;
    }

    private MedicalRecord record(long id, long patientId, long doctorId, String status) {
        MedicalRecord r = new MedicalRecord();
        r.setId(id);
        r.setPatientId(patientId);
        r.setPatientSysUserId(patientId);
        r.setDoctorId(doctorId);
        r.setDoctorSysUserId(doctorId);
        r.setStatus(status);
        r.setVersionNo(1);
        r.setPatientName("张三");
        r.setDoctorName("王医生");
        r.setHospitalName("市医院");
        r.setDepartment("内科");
        r.setCurrentMedicalHistory("咳嗽三天");
        r.setPastMedicalHistory("无");
        r.setRegistrationInfo("门诊");
        r.setCreatedAt(new Timestamp(new Date().getTime()));
        return r;
    }

    @Test
    @DisplayName("S3: COMPLETED -> sign -> evidence -> verify 三项通过；幂等重试不重复上链")
    void signEvidenceVerifyAndIdempotent() throws Exception {
        MedicalActor doc = actor(7L);
        when(actorResolver.current()).thenReturn(doc);
        lenient().when(profileMapper.selectByInfoId(7L)).thenReturn(doctor(7L));
        storedRecord = record(100L, 3L, 7L, MedicalRecord.STATUS_COMPLETED);
        storedVersion = new MedicalRecordVersion();
        storedVersion.setRecordId(100L);
        storedVersion.setVersionNo(1);
        storedVersion.setChangeType(MedicalRecordVersion.CHANGE_COMPLETE);

        JSONObject sign = svc.signRecord(100L);
        assertEquals(200, sign.getIntValue("code"), "sign: " + sign);
        String hash = sign.getString("contentHash");
        assertNotNull(hash);
        assertEquals(MedicalRecord.STATUS_SIGNED, storedRecord.getStatus());
        assertEquals(hash, storedVersion.getContentHash(), "签名时要把哈希写回版本快照");
        assertEquals(sign.getString("signature"), storedVersion.getDoctorSignature());

        JSONObject ev = svc.evidenceRecord(100L);
        assertEquals(200, ev.getIntValue("code"), "evidence: " + ev);
        assertTrue(ev.getString("txHash") != null && ev.getString("txHash").matches("^0x[0-9a-fA-F]{64}$"), "模拟交易哈希须为合法 0x+64hex: " + ev.getString("txHash"));
        assertEquals(MedicalRecord.STATUS_EVIDENCED, storedRecord.getStatus());
        assertEquals(1, gateway.storeCalls(), "一个版本只能上链一次");

        // 幂等重试：本地已有 EVIDENCED 且哈希一致 -> 直接返回，不再问链也不再上链
        int queriesBefore = gateway.queryCalls();
        JSONObject again = svc.evidenceRecord(100L);
        assertEquals(200, again.getIntValue("code"), "idempotent: " + again);
        assertTrue(again.getBooleanValue("idempotent"));
        assertEquals(1, gateway.storeCalls(), "重复提交不能产生第二笔链上存证");
        assertEquals(queriesBefore, gateway.queryCalls(), "本地已确证时无需再查链");

        JSONObject verify = svc.verifyRecord(100L);
        assertEquals(200, verify.getIntValue("code"), "verify: " + verify);
        assertTrue(verify.getBooleanValue("hashMatch"));
        assertTrue(verify.getBooleanValue("signatureValid"));
        assertTrue(verify.getBooleanValue("chainReceipt"));
        assertTrue(verify.getBooleanValue("trusted"));
        assertEquals(ev.getString("txHash"), verify.getString("txHash"));
    }

    @Test
    @DisplayName("S3: 链上没有这笔存证时 chainReceipt=false，不能只凭本地库判可信")
    void verifyRequiresChainReceipt() throws Exception {
        MedicalActor doc = actor(7L);
        when(actorResolver.current()).thenReturn(doc);
        lenient().when(profileMapper.selectByInfoId(7L)).thenReturn(doctor(7L));
        storedRecord = record(100L, 3L, 7L, MedicalRecord.STATUS_COMPLETED);
        storedVersion = new MedicalRecordVersion();
        storedVersion.setRecordId(100L);
        storedVersion.setVersionNo(1);

        assertEquals(200, svc.signRecord(100L).getIntValue("code"));
        assertEquals(200, svc.evidenceRecord(100L).getIntValue("code"));
        // 链被清空（模拟只改本地库伪造「已存证」）
        gateway.forgetAll();

        JSONObject verify = svc.verifyRecord(100L);
        assertEquals(200, verify.getIntValue("code"), "verify: " + verify);
        assertTrue(verify.getBooleanValue("hashMatch"), "本地内容哈希仍然对得上");
        assertTrue(verify.getBooleanValue("signatureValid"), "本地签名仍然有效");
        assertFalse(verify.getBooleanValue("chainReceipt"), "链上查不到就不能算有回执");
        assertFalse(verify.getBooleanValue("trusted"), "三项不全即不可信");
    }

    @Test
    @DisplayName("S3: 验真响应不得把 seed 占位 tx/block/contract/status 当真实回执返回")
    void verifyDoesNotExposeSeedPlaceholderReceipt() throws Exception {
        MedicalActor doc = actor(7L);
        when(actorResolver.current()).thenReturn(doc);
        lenient().when(profileMapper.selectByInfoId(7L)).thenReturn(doctor(7L));
        storedRecord = record(100L, 3L, 7L, MedicalRecord.STATUS_COMPLETED);
        storedVersion = new MedicalRecordVersion();
        storedVersion.setRecordId(100L);
        storedVersion.setVersionNo(1);

        assertEquals(200, svc.signRecord(100L).getIntValue("code"));
        // 模拟 seed 行：EVIDENCED + 占位 marker，但链上从未有这笔存证
        stored.setStatus(MedicalRecordEvidence.STATUS_EVIDENCED);
        stored.setTxHash(MedicalRecordEvidence.SEED_TX_HASH);
        stored.setBlockNumber("0");
        stored.setContractAddress(MedicalRecordEvidence.SEED_CONTRACT_ADDRESS);
        stored.setEvidenceTime(123L);

        JSONObject verify = svc.verifyRecord(100L);
        assertEquals(200, verify.getIntValue("code"), "verify: " + verify);
        assertTrue(verify.getBooleanValue("hashMatch"));
        assertTrue(verify.getBooleanValue("signatureValid"));
        assertFalse(verify.getBooleanValue("chainReceipt"));
        assertFalse(verify.getBooleanValue("trusted"));
        assertEquals(MedicalRecordEvidence.STATUS_PENDING, verify.getString("evidenceStatus"));
        assertFalse(verify.containsKey("txHash"), "verify 响应不能带出 seed txHash");
        assertFalse(verify.containsKey("blockNumber"));
        assertFalse(verify.containsKey("contractAddress"));
        assertFalse(verify.containsKey("evidenceTime"));
    }

    @Test
    @DisplayName("S3: 病历内容被改过 -> hashMatch=false，不可信")
    void tamperedContentFailsHashMatch() throws Exception {
        MedicalActor doc = actor(7L);
        when(actorResolver.current()).thenReturn(doc);
        lenient().when(profileMapper.selectByInfoId(7L)).thenReturn(doctor(7L));
        storedRecord = record(100L, 3L, 7L, MedicalRecord.STATUS_COMPLETED);
        storedVersion = new MedicalRecordVersion();
        storedVersion.setRecordId(100L);
        storedVersion.setVersionNo(1);

        assertEquals(200, svc.signRecord(100L).getIntValue("code"));
        assertEquals(200, svc.evidenceRecord(100L).getIntValue("code"));

        storedRecord.setCurrentMedicalHistory("咳嗽三天，已改成别的病史");

        JSONObject verify = svc.verifyRecord(100L);
        assertFalse(verify.getBooleanValue("hashMatch"));
        assertFalse(verify.getBooleanValue("trusted"));
    }

    @Test
    @DisplayName("S3: 已上链的版本不能再重新签署（否则本地签名与链上永久不一致）")
    void cannotReSignEvidencedRecord() throws Exception {
        MedicalActor doc = actor(7L);
        when(actorResolver.current()).thenReturn(doc);
        storedRecord = record(100L, 3L, 7L, MedicalRecord.STATUS_EVIDENCED);
        storedRecord.setContentHash("deadbeef");

        JSONObject sign = svc.signRecord(100L);
        assertEquals(400, sign.getIntValue("code"), "sign: " + sign);
        verify(versionMapper, never()).updateContentHashAndSignature(anyLong(), anyInt(), anyString(), anyString());
    }

    @Test
    @DisplayName("S3: 旧 v1 版本（canonicalVersion=1，无诊断字段）可验真通过")
    void verifyLegacyV1RecordPasses() throws Exception {
        MedicalActor doc = actor(7L);
        when(actorResolver.current()).thenReturn(doc);
        lenient().when(profileMapper.selectByInfoId(7L)).thenReturn(doctor(7L));
        storedRecord = record(100L, 3L, 7L, MedicalRecord.STATUS_COMPLETED);
        storedRecord.setDiagnoses(null);
        storedRecord.setTemplateVersion(null);
        storedVersion = new MedicalRecordVersion();
        storedVersion.setRecordId(100L);
        storedVersion.setVersionNo(1);
        storedVersion.setCanonicalVersion(MedicalRecordVersion.CANONICAL_V1);

        JSONObject sign = svc.signRecord(100L);
        assertEquals(200, sign.getIntValue("code"), "sign: " + sign);
        assertEquals(MedicalRecordHasher.CANONICAL_V1, storedVersion.getCanonicalVersion());
        JSONObject ev = svc.evidenceRecord(100L);
        assertEquals(200, ev.getIntValue("code"), "evidence: " + ev);

        JSONObject verify = svc.verifyRecord(100L);
        assertEquals(200, verify.getIntValue("code"), "verify: " + verify);
        assertTrue(verify.getBooleanValue("hashMatch"));
        assertTrue(verify.getBooleanValue("signatureValid"));
        assertTrue(verify.getBooleanValue("chainReceipt"));
        assertTrue(verify.getBooleanValue("trusted"));
        assertEquals(1, verify.getIntValue("canonicalVersion"));
    }

    @Test
    @DisplayName("S3: v2 记录（结构化诊断）签名+存证+验真通过，canonicalVersion=2")
    void verifyV2DiagnosisRecordPasses() throws Exception {
        MedicalActor doc = actor(7L);
        when(actorResolver.current()).thenReturn(doc);
        lenient().when(profileMapper.selectByInfoId(7L)).thenReturn(doctor(7L));
        storedRecord = record(100L, 3L, 7L, MedicalRecord.STATUS_COMPLETED);
        storedRecord.setTemplateVersion(MedicalRecord.TEMPLATE_OUTPATIENT_V1);
        com.ruoyi.system.domain.MedicalRecordDiagnosis dx = new com.ruoyi.system.domain.MedicalRecordDiagnosis();
        dx.setDiagnosisName("急性上呼吸道感染");
        dx.setDiagnosisCode("J06.9");
        dx.setPrimary(true);
        storedRecord.setDiagnoses(java.util.Collections.singletonList(dx));
        storedVersion = new MedicalRecordVersion();
        storedVersion.setRecordId(100L);
        storedVersion.setVersionNo(1);
        // 无历史版本时按记录写入 v2

        JSONObject sign = svc.signRecord(100L);
        assertEquals(200, sign.getIntValue("code"), "sign: " + sign);
        assertEquals(MedicalRecordHasher.CANONICAL_V2, storedVersion.getCanonicalVersion());
        JSONObject ev = svc.evidenceRecord(100L);
        assertEquals(200, ev.getIntValue("code"), "evidence: " + ev);

        JSONObject verify = svc.verifyRecord(100L);
        assertEquals(200, verify.getIntValue("code"), "verify: " + verify);
        assertTrue(verify.getBooleanValue("hashMatch"));
        assertTrue(verify.getBooleanValue("signatureValid"));
        assertTrue(verify.getBooleanValue("chainReceipt"));
        assertTrue(verify.getBooleanValue("trusted"));
        assertEquals(2, verify.getIntValue("canonicalVersion"));
        assertEquals(MedicalRecord.TEMPLATE_OUTPATIENT_V1, verify.getString("templateVersion"));
    }

    @Test
    @DisplayName("S3: 版本快照缺失时验真 fail-closed（不猜 v1/v2）")
    void verifyFailsClosedWhenVersionMissing() throws Exception {
        MedicalActor doc = actor(7L);
        when(actorResolver.current()).thenReturn(doc);
        storedRecord = record(100L, 3L, 7L, MedicalRecord.STATUS_COMPLETED);
        storedVersion = null; // version row missing

        JSONObject verify = svc.verifyRecord(100L);
        assertEquals(400, verify.getIntValue("code"), "verify: " + verify);
        assertFalse(verify.getBooleanValue("trusted"));
        assertTrue(String.valueOf(verify.get("msg")).contains("版本快照缺失"));
    }


    @Test
    @DisplayName("S3: 同一版本号已被另一份内容占用时拒绝重复上链")
    void rejectsSecondHashForSameVersion() throws Exception {
        MedicalActor doc = actor(7L);
        when(actorResolver.current()).thenReturn(doc);
        lenient().when(profileMapper.selectByInfoId(7L)).thenReturn(doctor(7L));
        storedRecord = record(100L, 3L, 7L, MedicalRecord.STATUS_SIGNED);
        storedRecord.setContentHash("hash-of-something-else");
        stored = new MedicalRecordEvidence();
        stored.setRecordId(100L);
        stored.setVersionNo(1);
        stored.setContentHash("hash-already-on-chain");
        stored.setStatus(MedicalRecordEvidence.STATUS_EVIDENCED);
        storedVersion = new MedicalRecordVersion();
        storedVersion.setRecordId(100L);
        storedVersion.setVersionNo(1);
        storedVersion.setDoctorSignature("sig");

        JSONObject ev = svc.evidenceRecord(100L);
        assertEquals(400, ev.getIntValue("code"), "evidence: " + ev);
        assertEquals(0, gateway.storeCalls());
    }

    @Test
    @DisplayName("S3: 链上失败必须清掉旧回执字段，不能把 seed marker 留在当前存证上")
    void chainFailureClearsStaleReceipt() throws Exception {
        MedicalActor doc = actor(7L);
        when(actorResolver.current()).thenReturn(doc);
        lenient().when(profileMapper.selectByInfoId(7L)).thenReturn(doctor(7L));
        storedRecord = record(100L, 3L, 7L, MedicalRecord.STATUS_COMPLETED);
        storedVersion = new MedicalRecordVersion();
        storedVersion.setRecordId(100L);
        storedVersion.setVersionNo(1);
        assertEquals(200, svc.signRecord(100L).getIntValue("code"));

        // 模拟旧 seed/上次失败遗留的回执字段
        stored.setTxHash("demo-local-seed-not-onchain");
        stored.setBlockNumber("0");
        stored.setContractAddress("demo-local-seed");
        stored.setEvidenceTime(123L);
        stored.setStatus(MedicalRecordEvidence.STATUS_PENDING);

        gateway.setFailStore(true);
        JSONObject failed = svc.evidenceRecord(100L);
        assertEquals(400, failed.getIntValue("code"), "failed: " + failed);
        // #126：非确定性的链写入失败结果未知，先保持 PENDING 交给对账；旧 seed 占位仍必须清空。
        assertEquals(MedicalRecordEvidence.STATUS_PENDING, stored.getStatus());
        assertNull(stored.getPendingTxHash());
        assertNull(stored.getTxHash(), "失败后不能保留旧 txHash/marker");
        assertNull(stored.getBlockNumber());
        assertNull(stored.getContractAddress());
        assertNull(stored.getEvidenceTime());
        assertNotNull(stored.getFailReason());
        assertFalse(stored.isRealChainReceipt());
    }

    @Test
    @DisplayName("S3: 本地库被重置但链上已有同一哈希：补写真实回执 txHash/blockNumber，验真通过")
    void chainHitBackfillsRealReceiptAndSignature() throws Exception {
        MedicalActor doc = actor(7L);
        when(actorResolver.current()).thenReturn(doc);
        lenient().when(profileMapper.selectByInfoId(7L)).thenReturn(doctor(7L));
        storedRecord = record(100L, 3L, 7L, MedicalRecord.STATUS_COMPLETED);
        storedVersion = new MedicalRecordVersion();
        storedVersion.setRecordId(100L);
        storedVersion.setVersionNo(1);
        JSONObject sign = svc.signRecord(100L);
        assertEquals(200, sign.getIntValue("code"));
        String hash = sign.getString("contentHash");

        // 模拟上一轮已真实上链（同一 recordId/versionNo/contentHash）
        EvidenceStoreCommand cmd = new EvidenceStoreCommand();
        cmd.setRecordId(100L);
        cmd.setVersionNo(1);
        cmd.setContentHash(hash);
        cmd.setDoctorSignature(sign.getString("signature"));
        cmd.setSignerPubKey(stored.getSignerPubKey());
        cmd.setOperatorId(7L);
        gateway.storeEvidence(cmd);

        // 模拟本地库被重置/回滚：只剩 seed marker 的旧行
        stored = new MedicalRecordEvidence();
        stored.setRecordId(100L);
        stored.setVersionNo(1);
        stored.setContentHash(hash);
        stored.setStatus(MedicalRecordEvidence.STATUS_FAILED);
        stored.setTxHash("demo-local-seed-not-onchain");
        stored.setBlockNumber("0");
        stored.setContractAddress("demo-local-seed");
        storedRecord.setStatus(MedicalRecord.STATUS_SIGNED);

        JSONObject ev = svc.evidenceRecord(100L);
        assertEquals(200, ev.getIntValue("code"), "chain-hit: " + ev);
        assertTrue(ev.getBooleanValue("idempotent"));
        assertTrue(stored.getTxHash() != null && stored.getTxHash().matches("^0x[0-9a-fA-F]{64}$"), "必须补回链上原始合法 txHash，而不是保留 marker: " + stored.getTxHash());
        assertEquals("1", stored.getBlockNumber());
        assertTrue(stored.isRealChainReceipt());
        assertEquals(1, gateway.storeCalls(), "链上已存在时不能再发一笔交易");

        JSONObject verify = svc.verifyRecord(100L);
        assertEquals(200, verify.getIntValue("code"), "verify: " + verify);
        assertTrue(verify.getBooleanValue("hashMatch"));
        assertTrue(verify.getBooleanValue("signatureValid"));
        assertTrue(verify.getBooleanValue("chainReceipt"));
        assertTrue(verify.getBooleanValue("trusted"));
        assertEquals(stored.getTxHash(), verify.getString("txHash"));
    }

    @Test
    @DisplayName("S3: 非责任医生不能签署/存证他人病历")
    void nonOwnerDoctorForbidden() throws Exception {
        MedicalActor other = actor(99L);
        when(actorResolver.current()).thenReturn(other);
        storedRecord = record(100L, 3L, 7L, MedicalRecord.STATUS_COMPLETED);

        JSONObject sign = svc.signRecord(100L);
        assertEquals(403, sign.getIntValue("code"), "sign: " + sign);
        JSONObject ev = svc.evidenceRecord(100L);
        assertEquals(403, ev.getIntValue("code"), "evidence: " + ev);
        assertEquals(0, gateway.storeCalls());
        verify(versionMapper, never()).updateContentHashAndSignature(anyLong(), anyInt(), anyString(), anyString());
        verify(medicalRecordMapper, never()).updateStatus(anyLong(), anyString(), anyInt(), any(), anyString());
    }

    @Test
    @DisplayName("S3: master key 不匹配时拒绝签署且不覆盖医生已有私钥密文")
    void wrongMasterKeyFailsWithoutOverwritingDoctorKey() throws Exception {
        MedicalActor doc = actor(7L);
        when(actorResolver.current()).thenReturn(doc);
        MedicalUserProfile profile = doctor(7L);
        String originalPub = profile.getSignPubKey();
        String originalCipher = profile.getSignPrivKeyCipher();
        lenient().when(profileMapper.selectByInfoId(7L)).thenReturn(profile);
        storedRecord = record(100L, 3L, 7L, MedicalRecord.STATUS_COMPLETED);
        storedVersion = new MedicalRecordVersion();
        storedVersion.setRecordId(100L);
        storedVersion.setVersionNo(1);
        // 运维临时给了另一把 master key
        set("signMasterKey", "ffffffffffffffffffffffffffffffff");

        JSONObject sign = svc.signRecord(100L);
        assertEquals(400, sign.getIntValue("code"), "sign: " + sign);
        assertTrue(String.valueOf(sign.getString("msg")).contains("已保留原密钥"), sign.getString("msg"));
        assertEquals(originalPub, profile.getSignPubKey(), "已有公钥不能被覆盖");
        assertEquals(originalCipher, profile.getSignPrivKeyCipher(), "已有私钥密文不能被覆盖");
        verify(profileMapper, never()).updateProfile(any());
        assertEquals(MedicalRecord.STATUS_COMPLETED, storedRecord.getStatus(), "签名失败不能推进状态");
        verify(versionMapper, never()).updateContentHashAndSignature(anyLong(), anyInt(), anyString(), anyString());
    }

    @Test
    @DisplayName("S3: 医生密钥对不完整（只有一半）时拒绝签署，不自动补全/覆盖")
    void incompleteDoctorKeyFailsWithoutOverwriting() throws Exception {
        MedicalActor doc = actor(7L);
        when(actorResolver.current()).thenReturn(doc);
        MedicalUserProfile profile = doctor(7L);
        profile.setSignPrivKeyCipher(null);
        String originalPub = profile.getSignPubKey();
        lenient().when(profileMapper.selectByInfoId(7L)).thenReturn(profile);
        storedRecord = record(100L, 3L, 7L, MedicalRecord.STATUS_COMPLETED);
        storedVersion = new MedicalRecordVersion();
        storedVersion.setRecordId(100L);
        storedVersion.setVersionNo(1);

        JSONObject sign = svc.signRecord(100L);
        assertEquals(400, sign.getIntValue("code"), "sign: " + sign);
        assertEquals(originalPub, profile.getSignPubKey());
        assertNull(profile.getSignPrivKeyCipher());
        verify(profileMapper, never()).updateProfile(any());
    }

    @Test
    @DisplayName("S3: 从未生成过密钥的医生档案（两字段都空）首次签署时生成并落库")
    void freshDoctorWithoutKeyGetsKeyOnFirstSign() throws Exception {
        MedicalActor doc = actor(7L);
        when(actorResolver.current()).thenReturn(doc);
        MedicalUserProfile profile = doctor(7L);
        profile.setSignPubKey(null);
        profile.setSignPrivKeyCipher(null);
        lenient().when(profileMapper.selectByInfoId(7L)).thenReturn(profile);
        storedRecord = record(100L, 3L, 7L, MedicalRecord.STATUS_COMPLETED);
        storedVersion = new MedicalRecordVersion();
        storedVersion.setRecordId(100L);
        storedVersion.setVersionNo(1);

        JSONObject sign = svc.signRecord(100L);
        assertEquals(200, sign.getIntValue("code"), "sign: " + sign);
        assertNotNull(profile.getSignPubKey());
        assertNotNull(profile.getSignPrivKeyCipher());
        verify(profileMapper).updateProfile(profile);
        assertTrue(signatureService.verify(sign.getString("contentHash"), sign.getString("signature"), profile.getSignPubKey()));
    }

    @Test
    @DisplayName("S3: 链上已有存证但回扫窗口内找不到原始交易时明确失败，不写入无 txHash 的 EVIDENCED")
    void chainHitWithoutOriginalTxFailsExplicitly() throws Exception {
        MedicalActor doc = actor(7L);
        when(actorResolver.current()).thenReturn(doc);
        lenient().when(profileMapper.selectByInfoId(7L)).thenReturn(doctor(7L));
        storedRecord = record(100L, 3L, 7L, MedicalRecord.STATUS_COMPLETED);
        storedVersion = new MedicalRecordVersion();
        storedVersion.setRecordId(100L);
        storedVersion.setVersionNo(1);
        JSONObject sign = svc.signRecord(100L);
        assertEquals(200, sign.getIntValue("code"));
        String hash = sign.getString("contentHash");

        // 链上有该内容，但网关没能找回原始 tx（回扫窗口内没有事件）
        com.ruoyi.system.service.blockchain.EvidenceOnChainReceipt found =
                new com.ruoyi.system.service.blockchain.EvidenceOnChainReceipt();
        found.setStatus("EVIDENCED");
        found.setContentHash(hash);
        found.setContractAddress("0xfake-evidence");
        FakeBlockchainEvidenceGateway noTxGateway = new FakeBlockchainEvidenceGateway() {
            @Override
            public com.ruoyi.system.service.blockchain.EvidenceOnChainReceipt queryEvidenceWithTx(
                    Long recordId, Integer versionNo, String contentHash) {
                return found;
            }
        };
        set("gateway", noTxGateway);
        storedRecord.setStatus(MedicalRecord.STATUS_SIGNED);
        stored.setStatus(MedicalRecordEvidence.STATUS_PENDING);
        stored.setTxHash(null);

        JSONObject ev = svc.evidenceRecord(100L);
        assertEquals(400, ev.getIntValue("code"), "must not pretend a receipt: " + ev);
        assertTrue(String.valueOf(ev.getString("msg")).contains("找回原始交易"), ev.getString("msg"));
        assertEquals(MedicalRecordEvidence.STATUS_PENDING, stored.getStatus());
        assertNull(stored.getTxHash());
        assertEquals(0, noTxGateway.storeCalls(), "不能靠重发交易冒充原始回执");
    }
    private MedicalActor actor(long infoId) throws Exception {
        return MedicalActor.of(doctor(infoId));
    }

}
