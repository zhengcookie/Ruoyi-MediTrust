package com.ruoyi.system.service;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import com.ruoyi.system.domain.MedicalRecord;
import com.ruoyi.system.domain.MedicalRecordDiagnosis;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

/**
 * #119 AC1：签署、存证、版本快照与验真重算必须走同一套规范化序列化与哈希函数。
 */
class MedicalRecordSharedHashTest {

    @Test
    @DisplayName("共用规范化序列化：canonicalJson 与 hash 对同一病历结果完全一致，与字段放入顺序无关")
    void canonicalJsonAndHashShareSingleRule() {
        MedicalRecord r = recordV2();
        Map<String, Object> fields = MedicalRecordHasher.canonicalFieldsForVersion(r, 2);
        String json1 = MedicalRecordCanonicalizer.canonicalJson(fields);
        String json2 = JSON.toJSONString(JSON.parseObject(MedicalRecordCanonicalizer.canonicalJson(MedicalRecordHasher.canonicalFieldsForVersion(r, 2))), com.alibaba.fastjson2.JSONWriter.Feature.MapSortField, com.alibaba.fastjson2.JSONWriter.Feature.WriteMapNullValue);
        assertEquals(json1, json2);
        assertEquals(MedicalRecordCanonicalizer.sha256Hex(JSON.parseObject(json2)), MedicalRecordHasher.hash(r, 2));
        assertEquals(MedicalRecordCanonicalizer.sha256Hex(fields), MedicalRecordHasher.hash(r, 2));

        // 等价副本（诊断前后空格、空编码、null primary 与 false primary 等价）哈希一致
        MedicalRecord copy = recordV2();
        copy.setDiagnoses(Arrays.asList(dx(" 高血压 ", " I10 ", true), dx("糖尿病", null, null)));
        assertEquals(MedicalRecordHasher.hash(r, 2), MedicalRecordHasher.hash(copy, 2));
        assertEquals(json2, JSON.toJSONString(JSON.parseObject(MedicalRecordCanonicalizer.canonicalJson(MedicalRecordHasher.canonicalFieldsForVersion(copy, 2))), com.alibaba.fastjson2.JSONWriter.Feature.MapSortField, com.alibaba.fastjson2.JSONWriter.Feature.WriteMapNullValue));
    }

    @Test
    @DisplayName("从版本快照重算哈希：忽略 status 等非规范字段，数值/诊断规范化与签署时哈希一致")
    void hashVersionSnapshotMatchesSignedHash() {
        MedicalRecord r = recordV2();
        r.setVersionNo(1);
        Map<String, Object> canonical = MedicalRecordHasher.canonicalFieldsForVersion(r, MedicalRecordHasher.CANONICAL_V2);
        JSONObject snapshot = new JSONObject(canonical);
        snapshot.put("status", "EVIDENCED");
        snapshot.put("snapshotExtra", "ignored");
        String signedHash = MedicalRecordHasher.hash(r, MedicalRecordHasher.CANONICAL_V2);

        assertEquals(signedHash, MedicalRecordHasher.hashSnapshot(snapshot.toJSONString(), MedicalRecordHasher.CANONICAL_V2));
        assertEquals(signedHash, MedicalRecordHasher.hashFields(snapshot, MedicalRecordHasher.CANONICAL_V2));

        // JSON 反序列化后数值可能是 Integer，null versionNo 也应回退到 1
        snapshot.put("versionNo", null);
        assertEquals(signedHash, MedicalRecordHasher.hashSnapshot(snapshot.toJSONString(), MedicalRecordHasher.CANONICAL_V2));
    }

    @Test
    @DisplayName("v1 快照重算与 v1 黄金哈希口径不漂移，篡改内容后哈希不同")
    void v1SnapshotHashStaysCompatible() {
        MedicalRecord r = new MedicalRecord();
        r.setId(100L);
        r.setVersionNo(2);
        r.setAppointmentId(11L);
        r.setPatientId(3L);
        r.setDoctorId(7L);
        r.setHospitalId(10L);
        r.setDepartmentId(20L);
        r.setPatientName("张三");
        r.setDoctorName("王医生");
        r.setHospitalName("市一医院");
        r.setDepartment("内科");
        r.setRegistrationInfo("门诊");
        r.setPastMedicalHistory("无");
        r.setCurrentMedicalHistory("咳嗽三天");

        assertEquals("0caab0874668cc65196c80585c51c41a34f786a63af85eea53f543c872c279f8",
                MedicalRecordHasher.hash(r, 1));
        JSONObject snap = new JSONObject(MedicalRecordHasher.canonicalFieldsForVersion(r, 1));
        snap.put("status", "SIGNED");
        assertEquals(MedicalRecordHasher.hash(r, 1), MedicalRecordHasher.hashSnapshot(snap.toJSONString(), 1));

        snap.put("currentMedicalHistory", "篡改后的病史");
        assertNotEquals(MedicalRecordHasher.hash(r, 1), MedicalRecordHasher.hashSnapshot(snap.toJSONString(), 1));
    }

    private static MedicalRecord recordV2() {
        MedicalRecord r = new MedicalRecord();
        r.setId(101L);
        r.setVersionNo(1);
        r.setAppointmentId(21L);
        r.setPatientId(3L);
        r.setDoctorId(7L);
        r.setHospitalId(10L);
        r.setDepartmentId(20L);
        r.setPatientName("李四");
        r.setDoctorName("赵医生");
        r.setHospitalName("市二医院");
        r.setDepartment("心血管内科");
        r.setRegistrationInfo("复诊");
        r.setPastMedicalHistory("无特殊");
        r.setCurrentMedicalHistory("头晕一周");
        r.setTemplateVersion("outpatient-v1");
        r.setDiagnoses(Arrays.asList(dx("高血压", "I10", true), dx("糖尿病", "", null)));
        return r;
    }

    private static MedicalRecordDiagnosis dx(String name, String code, Boolean primary) {
        MedicalRecordDiagnosis d = new MedicalRecordDiagnosis();
        d.setDiagnosisName(name);
        d.setDiagnosisCode(code);
        d.setPrimary(primary);
        return d;
    }
}
