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
import java.util.Collections;
import java.util.Date;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * #122 T04：签署时固化医生签名公钥快照；换钥后旧版本仍用签署时快照验签；
 * 快照为空时不拿医生档案最新公钥兜底；已上链版本禁止重签；医生端版本数据带出快照。
 */
@ExtendWith(MockitoExtension.class)
class T04PublicKeySnapshotTest {

    @Mock private MedicalRecordMapper medicalRecordMapper;
    @Mock private MedicalRecordVersionMapper versionMapper;
    @Mock private MedicalRecordEvidenceMapper evidenceMapper;
    @Mock private MedicalUserProfileMapper profileMapper;
    @Mock private MedicalActorResolver actorResolver;
    @Mock private MedicalAuditService auditService;
    @Mock private MedicalRecordAuthorizationMapper authorizationMapper;

    private TamperableGateway gateway;
    private DoctorSignatureService signatureService;
    private MedicalRecordEvidenceService svc;
    private final String masterKey = "0123456789abcdef0123456789abcdef";

    private MedicalRecordEvidence stored;
    private MedicalRecordVersion storedVersion;
    private MedicalRecord storedRecord;
    private MedicalUserProfile storedProfile;

    @BeforeEach
    void setUp() throws Exception {
        gateway = new TamperableGateway();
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
        lenient().when(profileMapper.selectByInfoId(anyLong()))
                .thenAnswer(inv -> storedProfile);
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

    private MedicalActor actor(long infoId) {
        MedicalActor a = new MedicalActor();
        a.setMedicalRole("doctor");
        a.setSysUserId(infoId);
        a.setInfoId(infoId);
        a.setRealName("王医生");
        return a;
    }

    private void prepareSignable() throws Exception {
        when(actorResolver.current()).thenReturn(actor(7L));
        storedProfile = doctor(7L);
        storedRecord = record(100L, 3L, 7L, MedicalRecord.STATUS_COMPLETED);
        storedVersion = new MedicalRecordVersion();
        storedVersion.setRecordId(100L);
        storedVersion.setVersionNo(1);
        storedVersion.setChangeType(MedicalRecordVersion.CHANGE_COMPLETE);
    }

    private void rotateProfileKey() throws Exception {
        DoctorSignatureService.KeyMaterial km = signatureService.generateKeyMaterial(masterKey);
        storedProfile.setSignPubKey(km.getPublicKeyBase64());
        storedProfile.setSignPrivKeyCipher(km.getPrivateKeyCipher());
    }

    @Test
    @DisplayName("#122 AC1: 签署时把当时医生公钥固化写入版本快照，响应与版本数据都带出")
    void signFreezesSignerPublicKeyIntoVersionSnapshot() throws Exception {
        prepareSignable();
        String signingPubKey = storedProfile.getSignPubKey();

        JSONObject sign = svc.signRecord(100L);
        assertEquals(200, sign.getIntValue("code"), "sign: " + sign);
        assertEquals(signingPubKey, sign.getString("signerPubKey"));
        assertEquals(signingPubKey, storedVersion.getSignerPubKey(), "版本记录必须固化签署时的医生公钥");
        assertEquals(signingPubKey, stored.getSignerPubKey());
        verify(versionMapper).updateSignerPubKey(100L, 1, signingPubKey);

        JSONObject verify = svc.verifyRecord(100L);
        assertEquals(200, verify.getIntValue("code"), "verify: " + verify);
        assertTrue(verify.getBooleanValue("signerPubKeyFixed"));
        assertEquals(signingPubKey, verify.getString("signerPubKey"));
        assertTrue(verify.getBooleanValue("signatureValid"));
    }

    @Test
    @DisplayName("#122 AC2: 医生换钥后旧版本验签仍用签署时快照公钥并通过；存证也用快照公钥")
    void rotatedDoctorKeyStillVerifiesOldVersionWithFrozenSnapshot() throws Exception {
        prepareSignable();
        String oldPubKey = storedProfile.getSignPubKey();
        JSONObject sign = svc.signRecord(100L);
        assertEquals(200, sign.getIntValue("code"), "sign: " + sign);
        String oldSignature = storedVersion.getDoctorSignature();
        clearInvocations(profileMapper);

        // 医生换钥：档案里换成新密钥对
        rotateProfileKey();
        String newPubKey = storedProfile.getSignPubKey();
        assertNotEquals(oldPubKey, newPubKey, "换钥后档案公钥必须变化");
        // 新私钥对旧签名无效，证明旧签名确实不是用新钥签的
        assertFalse(signatureService.verify(storedVersion.getContentHash(), oldSignature, newPubKey));

        JSONObject verify = svc.verifyRecord(100L);
        assertEquals(200, verify.getIntValue("code"), "verify: " + verify);
        assertTrue(verify.getBooleanValue("hashMatch"));
        assertTrue(verify.getBooleanValue("signerPubKeyFixed"));
        assertEquals(oldPubKey, verify.getString("signerPubKey"), "验签必须读版本自己的快照公钥");
        assertTrue(verify.getBooleanValue("signatureValid"), "换钥后旧版本仍应验签通过: " + verify);
        verify(profileMapper, never()).selectByInfoId(anyLong());

        // 存证同样只信版本快照：上链命令携带旧公钥，链上回执公钥 == 旧快照
        JSONObject ev = svc.evidenceRecord(100L);
        assertEquals(200, ev.getIntValue("code"), "evidence: " + ev);
        assertEquals(oldPubKey, stored.getSignerPubKey());
        assertEquals(oldPubKey, gateway.queryEvidence(100L, 1, stored.getContentHash()).getSignerPubKey());
        verify(profileMapper, never()).selectByInfoId(anyLong());

        JSONObject verifyAfterEvidence = svc.verifyRecord(100L);
        assertTrue(verifyAfterEvidence.getBooleanValue("signatureValid"));
        assertTrue(verifyAfterEvidence.getBooleanValue("chainReceipt"));
        assertTrue(verifyAfterEvidence.getBooleanValue("trusted"));
        verify(profileMapper, never()).selectByInfoId(anyLong());
    }

    @Test
    @DisplayName("#122 AC2: 版本快照为空时验签失败、存证拒绝，绝不拿医生档案最新公钥兜底")
    void missingSnapshotNeverFallsBackToLatestProfileKey() throws Exception {
        prepareSignable();
        assertEquals(200, svc.signRecord(100L).getIntValue("code"));
        clearInvocations(profileMapper);
        // 模拟历史版本：快照未固化（NULL），而档案里恰好有能验过该签名的公钥
        storedVersion.setSignerPubKey(null);
        assertTrue(signatureService.verify(storedVersion.getContentHash(), storedVersion.getDoctorSignature(),
                storedProfile.getSignPubKey()), "前提：档案最新公钥能验过该签名，才能证明没有兜底");

        JSONObject verify = svc.verifyRecord(100L);
        assertEquals(200, verify.getIntValue("code"), "verify: " + verify);
        assertTrue(verify.getBooleanValue("hashMatch"));
        assertFalse(verify.getBooleanValue("signerPubKeyFixed"), "未固化必须如实标记");
        assertNull(verify.getString("signerPubKey"));
        assertFalse(verify.getBooleanValue("signatureValid"), "快照为空不得用档案公钥验签通过");
        assertFalse(verify.getBooleanValue("trusted"));
        verify(profileMapper, never()).selectByInfoId(anyLong());

        int storesBefore = gateway.storeCalls();
        JSONObject ev = svc.evidenceRecord(100L);
        assertEquals(400, ev.getIntValue("code"), "evidence: " + ev);
        assertTrue(String.valueOf(ev.getString("msg")).contains("未固化"), ev.getString("msg"));
        assertEquals(storesBefore, gateway.storeCalls(), "未固化版本不得上链");
        verify(profileMapper, never()).selectByInfoId(anyLong());
    }

    @Test
    @DisplayName("#122 AC3: 已有有效锚定的版本重签被拒绝，原签名与快照不变")
    void anchoredVersionCannotBeReSignedAndOriginalSignatureIsUnchanged() throws Exception {
        prepareSignable();
        JSONObject sign = svc.signRecord(100L);
        assertEquals(200, sign.getIntValue("code"), "sign: " + sign);
        JSONObject ev = svc.evidenceRecord(100L);
        assertEquals(200, ev.getIntValue("code"), "evidence: " + ev);
        assertTrue(stored.isRealChainReceipt(), "前提：该版本已有真实链上回执");
        String originalSignature = storedVersion.getDoctorSignature();
        String originalSnapshot = storedVersion.getSignerPubKey();
        String originalHash = storedVersion.getContentHash();
        String originalTx = stored.getTxHash();
        // 即使病历状态被改回 SIGNED、医生换了新钥，已上链版本也不能被重签覆盖
        storedRecord.setStatus(MedicalRecord.STATUS_SIGNED);
        rotateProfileKey();
        clearInvocations(versionMapper, medicalRecordMapper, evidenceMapper);

        JSONObject reSign = svc.signRecord(100L);
        assertEquals(400, reSign.getIntValue("code"), "re-sign: " + reSign);
        assertTrue(String.valueOf(reSign.getString("msg")).contains("已上链"), reSign.getString("msg"));
        assertEquals(originalSignature, storedVersion.getDoctorSignature(), "原签名不得改变");
        assertEquals(originalSnapshot, storedVersion.getSignerPubKey(), "原快照不得改变");
        assertEquals(originalHash, storedVersion.getContentHash());
        assertEquals(originalTx, stored.getTxHash());
        verify(versionMapper, never()).updateContentHashAndSignature(anyLong(), anyInt(), anyString(), anyString());
        verify(versionMapper, never()).updateSignerPubKey(anyLong(), anyInt(), anyString());
        verify(medicalRecordMapper, never()).updateStatus(anyLong(), anyString(), anyInt(), any(), anyString());
        verify(evidenceMapper, never()).insertEvidence(any());
        verify(evidenceMapper, never()).updateEvidence(any());

        // 原签名仍可用原快照验真通过
        JSONObject verify = svc.verifyRecord(100L);
        assertTrue(verify.getBooleanValue("signatureValid"));
        assertTrue(verify.getBooleanValue("trusted"));
    }

    @Test
    @DisplayName("#122: 未上链版本换钥后允许重签，并把快照更新为新签署公钥")
    void unsignedVersionCanBeReSignedWithNewKeyAndSnapshotFollows() throws Exception {
        prepareSignable();
        assertEquals(200, svc.signRecord(100L).getIntValue("code"));
        String oldSignature = storedVersion.getDoctorSignature();
        String oldPubKey = storedVersion.getSignerPubKey();
        rotateProfileKey();
        String newPubKey = storedProfile.getSignPubKey();
        storedRecord.setStatus(MedicalRecord.STATUS_SIGNED);

        JSONObject reSign = svc.signRecord(100L);
        assertEquals(200, reSign.getIntValue("code"), "re-sign: " + reSign);
        assertNotEquals(oldSignature, storedVersion.getDoctorSignature());
        assertEquals(newPubKey, storedVersion.getSignerPubKey(), "重签后快照应是本次签署时的公钥");
        assertNotEquals(oldPubKey, storedVersion.getSignerPubKey());
        JSONObject verify = svc.verifyRecord(100L);
        assertTrue(verify.getBooleanValue("signatureValid"));
        assertEquals(newPubKey, verify.getString("signerPubKey"));
    }

    @Test
    @DisplayName("#122: 医生端病历版本数据返回每版签署公钥快照与是否已固化标记")
    void doctorVersionListExposesSignerPubKeySnapshot() throws Exception {
        BlockServiceImpl blockService = new BlockServiceImpl();
        setBlock(blockService, "actorResolver", actorResolver);
        setBlock(blockService, "auditService", auditService);
        setBlock(blockService, "medicalRecordMapper", medicalRecordMapper);
        setBlock(blockService, "authorizationMapper", authorizationMapper);
        setBlock(blockService, "versionMapper", versionMapper);
        when(actorResolver.current()).thenReturn(actor(7L));
        MedicalRecord r = record(100L, 3L, 7L, MedicalRecord.STATUS_EVIDENCED);
        when(medicalRecordMapper.selectMedicalRecordById(100L)).thenReturn(r);
        MedicalRecordVersion fixed = new MedicalRecordVersion();
        fixed.setVersionNo(1);
        fixed.setSignerPubKey("PUB_FROZEN");
        fixed.setCreatedAt(new Date());
        MedicalRecordVersion unfixed = new MedicalRecordVersion();
        unfixed.setVersionNo(2);
        unfixed.setSignerPubKey(null);
        when(versionMapper.selectByRecord(100L)).thenReturn(java.util.Arrays.asList(fixed, unfixed));

        List<JSONObject> versions = blockService.getMedicalRecordVersions(100L);
        assertEquals(2, versions.size());
        assertEquals("PUB_FROZEN", versions.get(0).getString("signerPubKey"));
        assertTrue(versions.get(0).getBooleanValue("signerPubKeyFixed"));
        assertNull(versions.get(1).getString("signerPubKey"));
        assertFalse(versions.get(1).getBooleanValue("signerPubKeyFixed"));
    }

    // ---------------- 快照固化失败 / 版本缺失 ----------------

    @Test
    @DisplayName("#122: 版本快照行缺失时拒绝签署，不写病历状态/版本签名/存证")
    void signWithoutVersionRowIsRejectedBeforeAnyWrite() throws Exception {
        prepareSignable();
        storedVersion = null;

        JSONObject sign = svc.signRecord(100L);
        assertEquals(400, sign.getIntValue("code"), "sign: " + sign);
        assertTrue(String.valueOf(sign.getString("msg")).contains("版本快照缺失"), sign.getString("msg"));
        assertEquals(MedicalRecord.STATUS_COMPLETED, storedRecord.getStatus());
        assertNull(storedRecord.getContentHash());
        assertNull(stored);
        verify(profileMapper, never()).selectByInfoId(anyLong());
        verify(versionMapper, never()).updateSignerPubKey(anyLong(), anyInt(), anyString());
        verify(versionMapper, never()).updateContentHashAndSignature(anyLong(), anyInt(), anyString(), anyString());
        verify(medicalRecordMapper, never()).updateStatus(anyLong(), anyString(), anyInt(), any(), anyString());
        verify(evidenceMapper, never()).insertEvidence(any());
        verify(evidenceMapper, never()).updateEvidence(any());
    }

    @Test
    @DisplayName("#122: 快照列未写进版本行（影响 0 行）时签署失败，不上报已固化，不写后续状态与存证")
    void signFailsWhenSnapshotColumnWasNotUpdated() throws Exception {
        prepareSignable();
        // doReturn 避免 when(...) 实际触发上面的 answer 把空串写进版本对象
        org.mockito.Mockito.doReturn(0).when(versionMapper).updateSignerPubKey(anyLong(), anyInt(), anyString());

        JSONObject sign = svc.signRecord(100L);
        assertEquals(400, sign.getIntValue("code"), "sign: " + sign);
        assertTrue(String.valueOf(sign.getString("msg")).contains("固化失败"), sign.getString("msg"));
        assertNull(storedVersion.getSignerPubKey(), "快照未落库时不得在版本对象上伪称已固化");
        assertNull(storedVersion.getDoctorSignature());
        assertEquals(MedicalRecord.STATUS_COMPLETED, storedRecord.getStatus());
        assertNull(storedRecord.getContentHash());
        assertNull(stored);
        verify(versionMapper, never()).updateContentHashAndSignature(anyLong(), anyInt(), anyString(), anyString());
        verify(versionMapper, never()).updateCanonicalVersion(anyLong(), anyInt(), anyInt());
        verify(medicalRecordMapper, never()).updateStatus(anyLong(), anyString(), anyInt(), any(), anyString());
        verify(evidenceMapper, never()).insertEvidence(any());
        verify(evidenceMapper, never()).updateEvidence(any());
    }

    // ---------------- 恢复路径：只接受与版本快照一致的链上回执 ----------------

    /** 签署后把本地版本自己的存证直接写进链（模拟本地回执丢失但链上确有原始存证） */
    private int seedChainFromSignedVersion() {
        EvidenceStoreCommand cmd = new EvidenceStoreCommand();
        cmd.setRecordId(100L);
        cmd.setVersionNo(1);
        cmd.setContentHash(storedVersion.getContentHash());
        cmd.setDoctorSignature(storedVersion.getDoctorSignature());
        cmd.setSignerPubKey(storedVersion.getSignerPubKey());
        cmd.setOperatorId(7L);
        gateway.storeEvidence(cmd);
        return gateway.storeCalls();
    }

    @Test
    @DisplayName("#122: 恢复路径接受哈希/签名/公钥都与版本快照一致的真实链上回执，补登本地且不重复上链")
    void recoveryAcceptsChainReceiptConsistentWithSnapshot() throws Exception {
        prepareSignable();
        assertEquals(200, svc.signRecord(100L).getIntValue("code"));
        seedChainFromSignedVersion();
        stored = null; // 本地回执丢失
        clearInvocations(versionMapper, medicalRecordMapper, evidenceMapper);

        JSONObject recovered = svc.evidenceRecord(100L);
        assertEquals(200, recovered.getIntValue("code"), "recovery: " + recovered);
        assertTrue(recovered.getBooleanValue("idempotent"));
        assertNotNull(stored);
        assertEquals(MedicalRecordEvidence.STATUS_EVIDENCED, stored.getStatus());
        assertEquals(storedVersion.getDoctorSignature(), stored.getDoctorSignature());
        assertEquals(storedVersion.getSignerPubKey(), stored.getSignerPubKey());
        assertTrue(stored.isRealChainReceipt());
        assertNotNull(stored.getTxHash());
        assertEquals(1, gateway.storeCalls(), "恢复不得再次调用 storeEvidence");
        verify(evidenceMapper).insertEvidence(stored);
        verify(versionMapper, never()).updateSignerPubKey(anyLong(), anyInt(), anyString());

        JSONObject verify = svc.verifyRecord(100L);
        assertTrue(verify.getBooleanValue("signatureValid"));
        assertTrue(verify.getBooleanValue("chainReceipt"));
        assertTrue(verify.getBooleanValue("trusted"));
    }

    @Test
    @DisplayName("#122: 恢复路径拒绝链上公钥与版本快照不一致的回执，不覆盖本地快照")
    void recoveryRejectsChainPubKeyDifferentFromSnapshot() throws Exception {
        assertRecoveryRejectedWhenChainField("pubKey", "0xEVIL_PUBKEY");
    }

    @Test
    @DisplayName("#122: 恢复路径拒绝链上签名为空或与版本签名不一致的回执")
    void recoveryRejectsMissingOrDifferentChainSignature() throws Exception {
        assertRecoveryRejectedWhenChainField("signature", "");
    }

    @Test
    @DisplayName("#122: 恢复路径拒绝链上签名非空但与版本签名不一致的回执")
    void recoveryRejectsDifferentChainSignature() throws Exception {
        assertRecoveryRejectedWhenChainField("signature", "QkFEU0lHTkFUVVJF");
    }

    @Test
    @DisplayName("#122: 恢复路径拒绝链上哈希与本地版本哈希不一致的回执")
    void recoveryRejectsChainContentHashDifferentFromLocal() throws Exception {
        assertRecoveryRejectedWhenChainField("contentHash", "0xDEADBEEF");
    }

    private void assertRecoveryRejectedWhenChainField(String field, String evilValue) throws Exception {
        prepareSignable();
        assertEquals(200, svc.signRecord(100L).getIntValue("code"));
        seedChainFromSignedVersion();
        stored = null; // 本地回执丢失，恢复路径才会走链上查询
        String originalSig = storedVersion.getDoctorSignature();
        String originalPubKey = storedVersion.getSignerPubKey();
        String originalHash = storedVersion.getContentHash();
        gateway.tamper = field;
        gateway.tamperValue = evilValue;
        clearInvocations(versionMapper, medicalRecordMapper, evidenceMapper);

        JSONObject recovery = svc.evidenceRecord(100L);
        assertEquals(400, recovery.getIntValue("code"), "recovery 应拒绝冲突回执: " + recovery);
        assertTrue(String.valueOf(recovery.getString("msg")).contains("冲突"), recovery.getString("msg"));
        assertNull(stored, "冲突回执不得写入本地存证行");
        assertEquals(1, gateway.storeCalls(), "冲突回执不得再调用 storeEvidence 覆盖");
        assertEquals(originalSig, storedVersion.getDoctorSignature());
        assertEquals(originalPubKey, storedVersion.getSignerPubKey());
        assertEquals(originalHash, storedVersion.getContentHash());
        verify(evidenceMapper, never()).insertEvidence(any());
        verify(evidenceMapper, never()).updateEvidence(any());
        verify(versionMapper, never()).updateContentHashAndSignature(anyLong(), anyInt(), anyString(), anyString());
        verify(versionMapper, never()).updateSignerPubKey(anyLong(), anyInt(), anyString());
        verify(medicalRecordMapper, never()).updateStatus(anyLong(), anyString(), anyInt(), any(), anyString());
    }

    // ---------------- 验真：存证行/链上公钥与快照不一致 ----------------

    @Test
    @DisplayName("#122: 存证行签名被改与版本快照不一致时验签不通过，不按存证行签名验签")
    void verifyRejectsEvidenceSignatureDifferentFromVersionSnapshot() throws Exception {
        prepareSignable();
        assertEquals(200, svc.signRecord(100L).getIntValue("code"));
        assertEquals(200, svc.evidenceRecord(100L).getIntValue("code"));
        stored.setDoctorSignature("QkFEU0lHTkFUVVJF"); // 只改本地存证行签名

        JSONObject verify = svc.verifyRecord(100L);
        assertEquals(200, verify.getIntValue("code"), "verify: " + verify);
        assertTrue(verify.getBooleanValue("hashMatch"));
        assertFalse(verify.getBooleanValue("signatureValid"), "存证行签名与版本快照冲突必须验签失败");
        assertFalse(verify.getBooleanValue("trusted"));
    }

    @Test
    @DisplayName("#122: 链上登记公钥与版本固化快照不一致时，回执不算数")
    void verifyRejectsChainReceiptWithDifferentSignerPubKey() throws Exception {
        prepareSignable();
        assertEquals(200, svc.signRecord(100L).getIntValue("code"));
        assertEquals(200, svc.evidenceRecord(100L).getIntValue("code"));
        gateway.tamper = "pubKey";
        gateway.tamperValue = "0xEVIL_PUBKEY";

        JSONObject verify = svc.verifyRecord(100L);
        assertEquals(200, verify.getIntValue("code"), "verify: " + verify);
        assertTrue(verify.getBooleanValue("signatureValid"), "本地版本快照与签名仍然自洽");
        assertFalse(verify.getBooleanValue("chainReceipt"), "链上公钥不是快照那一把，回执不能算数");
        assertFalse(verify.getBooleanValue("trusted"));
    }

    /** 可篡改链上查询回执字段的 fake：用于模拟链上内容与本地版本快照不一致 */
    private static class TamperableGateway extends FakeBlockchainEvidenceGateway {
        private String tamper;
        private String tamperValue;

        private EvidenceOnChainReceipt apply(EvidenceOnChainReceipt src) {
            if (src == null || tamper == null || !STATUS_EVIDENCED.equals(src.getStatus())) {
                return src;
            }
            EvidenceOnChainReceipt out = new EvidenceOnChainReceipt();
            out.setTxHash(src.getTxHash());
            out.setBlockNumber(src.getBlockNumber());
            out.setContractAddress(src.getContractAddress());
            out.setEvidenceTime(src.getEvidenceTime());
            out.setStatus(src.getStatus());
            out.setContentHash(src.getContentHash());
            out.setDoctorSignature(src.getDoctorSignature());
            out.setSignerPubKey(src.getSignerPubKey());
            if ("contentHash".equals(tamper)) out.setContentHash(tamperValue);
            if ("signature".equals(tamper)) out.setDoctorSignature(tamperValue);
            if ("pubKey".equals(tamper)) out.setSignerPubKey(tamperValue);
            return out;
        }

        @Override
        public EvidenceOnChainReceipt queryEvidenceWithTx(Long recordId, Integer versionNo, String contentHash) throws Exception {
            return apply(super.queryEvidenceWithTx(recordId, versionNo, contentHash));
        }

        @Override
        public EvidenceOnChainReceipt queryEvidenceAt(String contractAddress, Long recordId, Integer versionNo, String contentHash) {
            return apply(super.queryEvidenceAt(contractAddress, recordId, versionNo, contentHash));
        }

        @Override
        public EvidenceOnChainReceipt queryEvidence(Long recordId, Integer versionNo, String contentHash) {
            return apply(super.queryEvidence(recordId, versionNo, contentHash));
        }
    }

    private static void setBlock(BlockServiceImpl target, String name, Object value) throws Exception {
        java.lang.reflect.Field f = BlockServiceImpl.class.getDeclaredField(name);
        f.setAccessible(true);
        f.set(target, value);
    }
}
