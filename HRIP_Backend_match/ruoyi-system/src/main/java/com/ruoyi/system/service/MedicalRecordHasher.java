package com.ruoyi.system.service;

import com.ruoyi.system.domain.MedicalRecord;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * T3 S1：病历内容 → 规范化哈希（唯一哈希口径）。
 *
 * <p>版本快照落库、医生签名、链上存证、验真重算，四处必须用同一套字段和同一套序列化，
 * 否则「哈希一致」会变成一句空话：每个地方都算出一个不同但都「正确」的值。
 * 所以这里只留一份字段清单，其它地方一律调用它，不再各写一份 Map。
 */
public final class MedicalRecordHasher {

    private MedicalRecordHasher() {
    }

    /**
     * 参与哈希的字段（顺序固定，但 canonicalJson 仍会按键排序，顺序只影响可读性）。
     *
     * <p>不含 status / contentHash / updateBy / createdAt：状态流转与落库时间属于流程元数据，
     * 改了状态不代表病历内容被改，把它们算进哈希会让「完成」这一步自己把自己变成篡改。
     */
    public static Map<String, Object> canonicalFields(MedicalRecord record) {
        Map<String, Object> canonical = new LinkedHashMap<String, Object>();
        canonical.put("recordId", record.getId());
        canonical.put("versionNo", record.getVersionNo() == null ? 1 : record.getVersionNo());
        canonical.put("appointmentId", record.getAppointmentId());
        canonical.put("patientId", record.getPatientId());
        canonical.put("doctorId", record.getDoctorId());
        canonical.put("hospitalId", record.getHospitalId());
        canonical.put("departmentId", record.getDepartmentId());
        canonical.put("patientName", record.getPatientName());
        canonical.put("doctorName", record.getDoctorName());
        canonical.put("hospitalName", record.getHospitalName());
        canonical.put("department", record.getDepartment());
        canonical.put("registrationInfo", record.getRegistrationInfo());
        canonical.put("pastMedicalHistory", record.getPastMedicalHistory());
        canonical.put("currentMedicalHistory", record.getCurrentMedicalHistory());
        return canonical;
    }

    /** 病历内容的 SHA-256（hex） */
    public static String hash(MedicalRecord record) {
        return MedicalRecordCanonicalizer.sha256Hex(canonicalFields(record));
    }
}
