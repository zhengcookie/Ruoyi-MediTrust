package com.ruoyi.system.service;

import com.ruoyi.system.domain.MedicalRecord;
import com.ruoyi.system.domain.MedicalRecordDiagnosis;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * T3 S1：病历内容 → 规范化哈希（唯一哈希口径）。
 *
 * <p>版本快照落库、医生签名、链上存证、验真重算，四处必须用同一套字段和同一套序列化，
 * 否则「哈希一致」会变成一句空话：每个地方都算出一个不同但都「正确」的值。
 * 所以这里只留一份字段清单，其它地方一律调用它，不再各写一份 Map。
 *
 * <p>#85：v1 字段/口径冻结；v2 在 v1 基础上加入 canonicalVersion/templateVersion/diagnoses。
 * 以版本行 canonical_version 为权威时由调用方选择算法；新写入（含旧 DRAFT 产生的新版本）走 v2。
 */
public final class MedicalRecordHasher {

    public static final int CANONICAL_V1 = 1;
    public static final int CANONICAL_V2 = 2;
    public static final String TEMPLATE_OUTPATIENT_V1 = "outpatient-v1";
    public static final int MAX_DIAGNOSES = 10;

    private MedicalRecordHasher() {
    }

    /**
     * v1 参与哈希的字段（顺序固定，但 canonicalJson 仍会按键排序，顺序只影响可读性）。
     *
     * <p>不含 status / contentHash / updateBy / createdAt：状态流转与落库时间属于流程元数据，
     * 改了状态不代表病历内容被改，把它们算进哈希会让「完成」这一步自己把自己变成篡改。
     */
    public static Map<String, Object> canonicalFieldsV1(MedicalRecord record) {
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

    /** 兼容旧调用：等价于 v1 字段。 */
    public static Map<String, Object> canonicalFields(MedicalRecord record) {
        return canonicalFieldsV1(record);
    }

    /**
     * v2 规范化输入：在 v1 基础上加入 canonicalVersion/templateVersion/diagnoses。
     * diagnoses 保序；每项固定三键；name/code trim 且空串转 null；primary 缺省 false；空列表为 []。
     */
    public static Map<String, Object> canonicalFieldsV2(MedicalRecord record) {
        Map<String, Object> canonical = canonicalFieldsV1(record);
        canonical.put("canonicalVersion", CANONICAL_V2);
        canonical.put("templateVersion", normalizeTemplateVersion(record.getTemplateVersion()));
        canonical.put("diagnoses", normalizeDiagnoses(record.getDiagnoses()));
        return canonical;
    }

    public static String normalizeTemplateVersion(String templateVersion) {
        String trimmed = trimToNull(templateVersion);
        return trimmed == null ? TEMPLATE_OUTPATIENT_V1 : trimmed;
    }

    /**
     * 规范化诊断列表：保序，不排序；null/空 -> []；最多 10 条；忽略多余字段；不做内部空白折叠/大小写/全半角归一化。
     */
    public static List<Map<String, Object>> normalizeDiagnoses(List<MedicalRecordDiagnosis> diagnoses) {
        if (diagnoses == null || diagnoses.isEmpty()) {
            return Collections.emptyList();
        }
        if (diagnoses.size() > MAX_DIAGNOSES) {
            throw new IllegalArgumentException("诊断最多 " + MAX_DIAGNOSES + " 条");
        }
        List<Map<String, Object>> out = new ArrayList<Map<String, Object>>(diagnoses.size());
        for (int i = 0; i < diagnoses.size(); i++) {
            MedicalRecordDiagnosis d = diagnoses.get(i);
            if (d == null) {
                throw new IllegalArgumentException("诊断项不能为空");
            }
            Map<String, Object> item = new LinkedHashMap<String, Object>();
            item.put("diagnosisName", trimToNull(d.getDiagnosisName()));
            item.put("diagnosisCode", trimToNull(d.getDiagnosisCode()));
            item.put("primary", d.getPrimary() != null && d.getPrimary().booleanValue());
            out.add(item);
        }
        return out;
    }

    public static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    /** 判断病历是否走 v2 口径（新写入/新版本）。旧记录 diagnoses 与 templateVersion 均为空时走 v1。 */
    public static boolean usesV2(MedicalRecord record) {
        if (record == null) {
            return false;
        }
        return record.getDiagnoses() != null || trimToNull(record.getTemplateVersion()) != null;
    }

    public static int resolveCanonicalVersion(MedicalRecord record) {
        return usesV2(record) ? CANONICAL_V2 : CANONICAL_V1;
    }

    public static Map<String, Object> canonicalFieldsForVersion(MedicalRecord record, int canonicalVersion) {
        if (canonicalVersion == CANONICAL_V2) {
            return canonicalFieldsV2(record);
        }
        return canonicalFieldsV1(record);
    }

    /** 病历内容的 SHA-256（hex） */
    public static String hash(MedicalRecord record) {
        return hash(record, resolveCanonicalVersion(record));
    }

    /** 按指定 canonical 版本计算哈希（验真/版本行权威）。 */
    public static String hash(MedicalRecord record, int canonicalVersion) {
        return MedicalRecordCanonicalizer.sha256Hex(canonicalFieldsForVersion(record, canonicalVersion));
    }
}
