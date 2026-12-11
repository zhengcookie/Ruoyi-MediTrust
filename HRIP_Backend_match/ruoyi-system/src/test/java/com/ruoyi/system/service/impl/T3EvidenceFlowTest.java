package com.ruoyi.system.service.impl;

import com.alibaba.fastjson2.JSONObject;
import com.ruoyi.system.domain.MedicalRecord;
import com.ruoyi.system.domain.MedicalRecordVersion;
import com.ruoyi.system.domain.MedicalUserProfile;
import com.ruoyi.system.domain.MedicalRecordEvidence;
import com.ruoyi.system.mapper.MedicalRecordEvidenceMapper;
import com.ruoyi.system.mapper.MedicalRecordMapper;
import com.ruoyi.system.mapper.MedicalRecordVersionMapper;
import com.ruoyi.system.mapper.MedicalUserProfileMapper;
import com.ruoyi.system.service.DoctorSignatureService;
import com.ruoyi.system.service.IMedicalIdentityService;
import com.ruoyi.system.service.MedicalAuditService;
import com.ruoyi.system.service.MedicalRecordEvidenceService;
import com.ruoyi.system.service.blockchain.BlockchainEvidenceGateway;
import com.ruoyi.system.service.blockchain.EvidenceOnChainReceipt;
import com.ruoyi.system.service.blockchain.EvidenceStoreCommand;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Date;
import java.sql.Timestamp;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * T3 缝 S3：存证网关 + 状态机（唯一链边界，可 fake）。
 */
@ExtendWith(MockitoExtension.class)
class T3EvidenceFlowTest {

    @Mock private MedicalRecordMapper medicalRecordMapper;
    @Mock private MedicalRecordVersionMapper versionMapper;
    @Mock private MedicalRecordEvidenceMapper evidenceMapper;
    @Mock private MedicalUserProfileMapper profileMapper;
    @Mock private IMedicalIdentityService identityService;
    @Mock private MedicalAuditService auditService;
    @Mock private BlockchainEvidenceGateway gateway;

    private DoctorSignatureService signatureService;
    private MedicalRecordEvidenceService svc;
    private final String masterKey = "0123456789abcdef0123456789abcdef";

    @BeforeEach
    void setUp() throws Exception {
        signatureService = new DoctorSignatureService();
        svc = new MedicalRecordEvidenceService();
        // inject
        set("medicalRecordMapper", medicalRecordMapper);
        set("versionMapper", versionMapper);
        set("evidenceMapper", evidenceMapper);
        set("profileMapper", profileMapper);
        set("identityService", identityService);
        set("auditService", auditService);
        set("gateway", gateway);
        set("signatureService", signatureService);
        set("signMasterKey", masterKey);
    }

    private void set(String name, Object value) throws Exception {
        java.lang.reflect.Field f = MedicalRecordEvidenceService.class.getDeclaredField(name);
        f.setAccessible(true);
        f.set(svc, value);
    }

    private MedicalUserProfile doctor(long infoId) throws Exception {
        MedicalUserProfile p = new MedicalUserProfile();
        p.setSysUserId(10L);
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
        r.setDoctorId(doctorId);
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
        MedicalUserProfile doc = doctor(7L);
        when(identityService.currentProfile()).thenReturn(doc);
        MedicalRecord rec = record(100L, 3L, 7L, MedicalRecord.STATUS_COMPLETED);
        when(medicalRecordMapper.selectMedicalRecordById(100L)).thenReturn(rec);
        when(profileMapper.selectByInfoId(7L)).thenReturn(doc);

        MedicalRecordEvidence pending = new MedicalRecordEvidence();
        pending.setRecordId(100L);
        pending.setVersionNo(1);
        pending.setStatus(MedicalRecordEvidence.STATUS_PENDING);

        MedicalRecordEvidence evidencedRow = new MedicalRecordEvidence();
        evidencedRow.setRecordId(100L);
        evidencedRow.setVersionNo(1);
        evidencedRow.setTxHash("0xabc");
        evidencedRow.setBlockNumber("88");
        evidencedRow.setContractAddress("0xevidence");
        evidencedRow.setEvidenceTime(1710000000L);
        evidencedRow.setStatus(MedicalRecordEvidence.STATUS_EVIDENCED);

        // sign() reads once (null), evidence() reads once (pending), idempotent retry reads once (evidenced), verify reads once (evidenced)
        when(evidenceMapper.selectByRecordAndVersion(eq(100L), eq(1))).thenReturn(null, pending, evidencedRow, evidencedRow);

        EvidenceOnChainReceipt receipt = new EvidenceOnChainReceipt();
        receipt.setTxHash("0xabc");
        receipt.setBlockNumber("88");
        receipt.setContractAddress("0xevidence");
        receipt.setEvidenceTime(1710000000L);
        receipt.setStatus(MedicalRecordEvidence.STATUS_EVIDENCED);
        when(gateway.storeEvidence(any(EvidenceStoreCommand.class))).thenReturn(receipt);

        JSONObject sign = svc.signRecord(100L);
        assertEquals(200, sign.getIntValue("code"), "sign: " + sign);
        verify(medicalRecordMapper).updateStatus(eq(100L), eq(MedicalRecord.STATUS_SIGNED), eq(1), anyString(), eq("7"));
        verify(versionMapper).updateContentHashAndSignature(eq(100L), eq(1), anyString(), anyString());

        // after sign, record becomes SIGNED
        MedicalRecord signed = record(100L, 3L, 7L, MedicalRecord.STATUS_SIGNED);
        // compute hash same way as service will
        String hash = svc.computeRecordHash(signed);
        signed.setContentHash(hash);
        when(medicalRecordMapper.selectMedicalRecordById(100L)).thenReturn(signed);
        MedicalRecordVersion v = new MedicalRecordVersion();
        v.setRecordId(100L); v.setVersionNo(1); v.setContentHash(hash);
        v.setDoctorSignature(sign.getString("signature"));
        when(versionMapper.selectByRecordAndVersion(100L, 1)).thenReturn(v);

        pending.setContentHash(hash);
        pending.setDoctorSignature(sign.getString("signature"));
        pending.setSignerPubKey(doc.getSignPubKey());
        evidencedRow.setContentHash(hash);
        evidencedRow.setDoctorSignature(sign.getString("signature"));
        evidencedRow.setSignerPubKey(doc.getSignPubKey());

        JSONObject ev = svc.evidenceRecord(100L);
        assertEquals(200, ev.getIntValue("code"), "evidence: " + ev);
        assertEquals("0xabc", ev.getString("txHash"));
        verify(gateway, times(1)).storeEvidence(any(EvidenceStoreCommand.class));
        verify(evidenceMapper).updateEvidence(any(MedicalRecordEvidence.class));
        verify(medicalRecordMapper).updateStatus(eq(100L), eq(MedicalRecord.STATUS_EVIDENCED), eq(1), eq(hash), eq("7"));

        // idempotent retry: existing evidenced record should not call gateway again
        MedicalRecord evidenced = record(100L, 3L, 7L, MedicalRecord.STATUS_EVIDENCED);
        evidenced.setContentHash(hash);
        when(medicalRecordMapper.selectMedicalRecordById(100L)).thenReturn(evidenced);

        JSONObject ev2 = svc.evidenceRecord(100L);
        assertEquals(200, ev2.getIntValue("code"), "idempotent: " + ev2);
        assertEquals(Boolean.TRUE, ev2.getBoolean("idempotent"));
        verify(gateway, times(1)).storeEvidence(any(EvidenceStoreCommand.class)); // still once

        // verify: hash match + signature valid + receipt present
        JSONObject verify = svc.verifyRecord(100L);
        assertEquals(200, verify.getIntValue("code"), "verify: " + verify);
        assertTrue(verify.getBooleanValue("hashMatch"));
        assertTrue(verify.getBooleanValue("signatureValid"));
        assertTrue(verify.getBooleanValue("chainReceipt"));
        assertEquals("0xabc", verify.getString("txHash"));
    }

    @Test
    @DisplayName("S3: 非责任医生不能签署/存证他人病历")
    void nonOwnerDoctorForbidden() throws Exception {
        MedicalUserProfile other = doctor(99L);
        when(identityService.currentProfile()).thenReturn(other);
        MedicalRecord rec = record(100L, 3L, 7L, MedicalRecord.STATUS_COMPLETED);
        when(medicalRecordMapper.selectMedicalRecordById(100L)).thenReturn(rec);

        JSONObject sign = svc.signRecord(100L);
        assertEquals(403, sign.getIntValue("code"), "sign: " + sign);
        verify(gateway, never()).storeEvidence(any());
        verify(versionMapper, never()).updateContentHashAndSignature(anyLong(), anyInt(), anyString(), anyString());
    }
}
