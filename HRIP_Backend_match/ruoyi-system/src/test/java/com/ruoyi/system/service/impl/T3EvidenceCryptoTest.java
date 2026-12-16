package com.ruoyi.system.service.impl;

import com.ruoyi.system.domain.MedicalRecord;
import com.ruoyi.system.service.MedicalRecordCanonicalizer;
import com.ruoyi.system.service.MedicalRecordHasher;
import com.ruoyi.system.service.DoctorSignatureService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * T3 缝 S1/S2：规范化哈希与医生签名（纯逻辑，无 DB/链）。
 */
class T3EvidenceCryptoTest {

    @Test
    @DisplayName("S1: 同一内容规范化哈希稳定；任一字段变化则哈希变化")
    void canonicalHashStableAndSensitive() {
        Map<String, Object> a = new LinkedHashMap<>();
        a.put("recordId", 100L);
        a.put("patientId", 3L);
        a.put("doctorId", 7L);
        a.put("diagnosis", "感冒");
        a.put("treatment", "休息");

        String h1 = MedicalRecordCanonicalizer.sha256Hex(a);
        String h2 = MedicalRecordCanonicalizer.sha256Hex(a);
        assertEquals(h1, h2, "同一内容哈希必须稳定");
        assertEquals(64, h1.length());
        assertTrue(h1.matches("[0-9a-f]{64}"));

        Map<String, Object> changed = new LinkedHashMap<>(a);
        changed.put("diagnosis", "感冒 ");
        String h3 = MedicalRecordCanonicalizer.sha256Hex(changed);
        assertNotEquals(h1, h3, "任一字段变化后哈希必须变化");
    }

    @Test
    @DisplayName("S1: 字段顺序不影响哈希（规范化按 key 排序）")
    void canonicalHashOrderIndependent() {
        Map<String, Object> a = new LinkedHashMap<>();
        a.put("recordId", 100L);
        a.put("doctorId", 7L);
        a.put("patientId", 3L);
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("doctorId", 7L);
        b.put("patientId", 3L);
        b.put("recordId", 100L);
        assertEquals(MedicalRecordCanonicalizer.sha256Hex(a), MedicalRecordCanonicalizer.sha256Hex(b));
    }

    @Test
    @DisplayName("S1: 病历哈希只有一套口径——改内容才变，改状态不变")
    void recordHashCoversContentNotWorkflowState() {
        MedicalRecord record = new MedicalRecord();
        record.setId(100L);
        record.setVersionNo(2);
        record.setPatientId(3L);
        record.setDoctorId(7L);
        record.setPatientName("张三");
        record.setDoctorName("王医生");
        record.setCurrentMedicalHistory("咳嗽三天");

        String h1 = MedicalRecordHasher.hash(record);
        assertEquals(h1, MedicalRecordHasher.hash(record), "同一份病历必须算出同一个哈希");
        assertEquals(64, h1.length());

        // 状态流转不属于病历内容：DRAFT -> COMPLETED 不该把自己判成篡改
        record.setStatus(MedicalRecord.STATUS_COMPLETED);
        assertEquals(h1, MedicalRecordHasher.hash(record));

        record.setCurrentMedicalHistory("咳嗽三天，已加用抗生素");
        assertNotEquals(h1, MedicalRecordHasher.hash(record), "内容变了哈希必须变");
    }

    @Test
    @DisplayName("S1-v1: 旧 v1 黄金样例哈希固定不漂移（issue #85）")
    void v1GoldenHashFrozen() {
        MedicalRecord record = new MedicalRecord();
        record.setId(100L);
        record.setVersionNo(2);
        record.setAppointmentId(11L);
        record.setPatientId(3L);
        record.setDoctorId(7L);
        record.setHospitalId(10L);
        record.setDepartmentId(20L);
        record.setPatientName("张三");
        record.setDoctorName("王医生");
        record.setHospitalName("市一医院");
        record.setDepartment("内科");
        record.setRegistrationInfo("门诊");
        record.setPastMedicalHistory("无");
        record.setCurrentMedicalHistory("咳嗽三天");
        // no diagnoses/templateVersion => v1

        assertEquals("0caab0874668cc65196c80585c51c41a34f786a63af85eea53f543c872c279f8",
                MedicalRecordHasher.hash(record));
        assertEquals(MedicalRecordHasher.CANONICAL_V1,
                MedicalRecordHasher.resolveCanonicalVersion(record));
    }

    @Test
    @DisplayName("S1-v2: v2 哈希纳入 canonicalVersion/templateVersion/diagnoses，且保序/trim/空串转null/primary缺省false")
    void v2CanonicalHashCoversDiagnoses() {
        MedicalRecord record = baseV2Record();
        record.setDiagnoses(java.util.Arrays.asList(
                dx(" 感冒 ", " J06.9 ", true),
                dx("咳嗽", "", null)
        ));
        record.setTemplateVersion("outpatient-v1");

        String h1 = MedicalRecordHasher.hash(record);
        assertEquals(h1, MedicalRecordHasher.hash(record));
        assertEquals(MedicalRecordHasher.CANONICAL_V2, MedicalRecordHasher.resolveCanonicalVersion(record));

        // same semantic after normalization
        MedicalRecord normalizedSame = baseV2Record();
        com.ruoyi.system.domain.MedicalRecordDiagnosis d1 = dx("感冒", "J06.9", true);
        com.ruoyi.system.domain.MedicalRecordDiagnosis d2 = dx("咳嗽", null, false);
        normalizedSame.setDiagnoses(java.util.Arrays.asList(d1, d2));
        normalizedSame.setTemplateVersion(MedicalRecord.TEMPLATE_OUTPATIENT_V1);
        assertEquals(h1, MedicalRecordHasher.hash(normalizedSame));

        // order matters
        MedicalRecord reordered = baseV2Record();
        reordered.setTemplateVersion("outpatient-v1");
        reordered.setDiagnoses(java.util.Arrays.asList(dx("咳嗽", null, false), dx("感冒", "J06.9", true)));
        assertNotEquals(h1, MedicalRecordHasher.hash(reordered));

        // diagnosis field changes hash
        MedicalRecord changed = baseV2Record();
        changed.setTemplateVersion("outpatient-v1");
        changed.setDiagnoses(java.util.Arrays.asList(dx("感冒", "J06.9", false), dx("咳嗽", null, false)));
        assertNotEquals(h1, MedicalRecordHasher.hash(changed));

        // template version changes hash
        MedicalRecord otherTemplate = baseV2Record();
        otherTemplate.setTemplateVersion("other-template");
        otherTemplate.setDiagnoses(java.util.Arrays.asList(dx("感冒", "J06.9", true), dx("咳嗽", null, false)));
        assertNotEquals(h1, MedicalRecordHasher.hash(otherTemplate));
    }

    @Test
    @DisplayName("S1-v2: 空诊断列表与 null 诊断在 v2 语义下都是 []，且忽略多余字段不进入 canonical")
    void v2EmptyDiagnosesAndExtraFields() {
        MedicalRecord nullList = baseV2Record();
        nullList.setTemplateVersion(MedicalRecord.TEMPLATE_OUTPATIENT_V1);
        nullList.setDiagnoses(null);

        MedicalRecord emptyList = baseV2Record();
        emptyList.setTemplateVersion(MedicalRecord.TEMPLATE_OUTPATIENT_V1);
        emptyList.setDiagnoses(java.util.Collections.emptyList());

        assertEquals(MedicalRecordHasher.hash(nullList), MedicalRecordHasher.hash(emptyList));

        // explicit v2 (template present) differs from v1 (no template, no diagnoses)
        MedicalRecord v1 = baseV2Record();
        assertNotEquals(MedicalRecordHasher.hash(v1), MedicalRecordHasher.hash(emptyList));
    }

    private static MedicalRecord baseV2Record() {
        MedicalRecord record = new MedicalRecord();
        record.setId(100L);
        record.setVersionNo(2);
        record.setAppointmentId(11L);
        record.setPatientId(3L);
        record.setDoctorId(7L);
        record.setHospitalId(10L);
        record.setDepartmentId(20L);
        record.setPatientName("张三");
        record.setDoctorName("王医生");
        record.setHospitalName("市一医院");
        record.setDepartment("内科");
        record.setRegistrationInfo("门诊");
        record.setPastMedicalHistory("无");
        record.setCurrentMedicalHistory("咳嗽三天");
        return record;
    }

    private static com.ruoyi.system.domain.MedicalRecordDiagnosis dx(String name, String code, Boolean primary) {
        com.ruoyi.system.domain.MedicalRecordDiagnosis d = new com.ruoyi.system.domain.MedicalRecordDiagnosis();
        d.setDiagnosisName(name);
        d.setDiagnosisCode(code);
        d.setPrimary(primary);
        return d;
    }

    @Test
    @DisplayName("S2: 医生签名可验签；篡改哈希则验签失败；私钥密文可解密回用")
    void signVerifyAndEncryptedCustody() throws Exception {
        DoctorSignatureService svc = new DoctorSignatureService();
        String masterKey = "0123456789abcdef0123456789abcdef"; // 32 bytes for AES-256

        DoctorSignatureService.KeyMaterial km = svc.generateKeyMaterial(masterKey);
        assertNotNull(km.getPublicKeyBase64());
        assertNotNull(km.getPrivateKeyCipher());
        assertFalse(km.getPrivateKeyCipher().contains(km.getPublicKeyBase64()));
        assertFalse(km.getPrivateKeyCipher().equals(masterKey));

        String hash = MedicalRecordCanonicalizer.sha256Hex("record:100:v1");
        String signature = svc.sign(hash, km.getPrivateKeyCipher(), masterKey);
        assertNotNull(signature);
        assertTrue(svc.verify(hash, signature, km.getPublicKeyBase64()));

        // tampered content/hash -> verify fails
        String otherHash = MedicalRecordCanonicalizer.sha256Hex("record:100:v1-tampered");
        assertFalse(svc.verify(otherHash, signature, km.getPublicKeyBase64()));

        // wrong key -> cannot verify
        DoctorSignatureService.KeyMaterial other = svc.generateKeyMaterial(masterKey);
        assertFalse(svc.verify(hash, signature, other.getPublicKeyBase64()));
    }
}
