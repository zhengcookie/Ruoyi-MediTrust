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
