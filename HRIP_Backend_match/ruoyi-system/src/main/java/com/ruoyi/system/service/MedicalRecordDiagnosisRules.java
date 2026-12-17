package com.ruoyi.system.service;

import com.ruoyi.system.domain.MedicalRecord;
import com.ruoyi.system.domain.MedicalRecordDiagnosis;

import java.util.ArrayList;
import java.util.List;

/**
 * #85 结构化诊断的唯一规则入口。
 *
 * <p>草稿写入（规范化/落库）、规范哈希（{@link MedicalRecordHasher}）、完成/签署前校验
 * 都调用这里，避免 BlockService 与 EvidenceService 各自复制一份「最多 10 条 / 恰好 1 条主要诊断」。
 */
public final class MedicalRecordDiagnosisRules {

    private MedicalRecordDiagnosisRules() {
    }

    /**
     * 写入/哈希共用的规范化：保序；null 统一为 []；name/code trim 且空串转 null；primary 缺省 false。
     * 超过上限或存在 null 项抛 {@link IllegalArgumentException}（消息与接口错误口径一致）。
     */
    public static List<MedicalRecordDiagnosis> normalizeForStorage(List<MedicalRecordDiagnosis> diagnoses) {
        List<MedicalRecordDiagnosis> out = new ArrayList<MedicalRecordDiagnosis>();
        if (diagnoses == null || diagnoses.isEmpty()) {
            return out;
        }
        if (diagnoses.size() > MedicalRecord.MAX_DIAGNOSES) {
            throw new IllegalArgumentException("诊断最多 " + MedicalRecord.MAX_DIAGNOSES + " 条");
        }
        for (int i = 0; i < diagnoses.size(); i++) {
            MedicalRecordDiagnosis item = diagnoses.get(i);
            if (item == null) {
                throw new IllegalArgumentException("诊断项不能为空");
            }
            MedicalRecordDiagnosis n = new MedicalRecordDiagnosis();
            n.setDiagnosisName(MedicalRecordHasher.trimToNull(item.getDiagnosisName()));
            n.setDiagnosisCode(MedicalRecordHasher.trimToNull(item.getDiagnosisCode()));
            n.setPrimary(item.getPrimary() != null && item.getPrimary().booleanValue());
            out.add(n);
        }
        return out;
    }

    /**
     * 完成/签署前校验：至少 1 条、最多 10 条、每项非空且名称非空、恰好 1 条主要诊断。
     *
     * @return 不满足时返回面向用户的错误消息；满足返回 null
     */
    public static String validateForFinalize(List<MedicalRecordDiagnosis> diagnoses) {
        if (diagnoses == null || diagnoses.isEmpty()) {
            return "完成/签署前至少填写 1 条诊断，且必须有且仅有 1 条主要诊断";
        }
        if (diagnoses.size() > MedicalRecord.MAX_DIAGNOSES) {
            return "诊断最多 " + MedicalRecord.MAX_DIAGNOSES + " 条";
        }
        int primaryCount = 0;
        for (int i = 0; i < diagnoses.size(); i++) {
            MedicalRecordDiagnosis item = diagnoses.get(i);
            if (item == null) {
                return "诊断项不能为空";
            }
            if (MedicalRecordHasher.trimToNull(item.getDiagnosisName()) == null) {
                return "诊断名称不能为空";
            }
            if (item.getPrimary() != null && item.getPrimary().booleanValue()) {
                primaryCount++;
            }
        }
        if (primaryCount != 1) {
            return "完成/签署前必须有且仅有 1 条主要诊断";
        }
        return null;
    }
}
