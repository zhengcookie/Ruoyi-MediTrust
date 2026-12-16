package com.ruoyi.system.domain;

import lombok.Data;

import java.io.Serializable;

/**
 * 结构化诊断项（#85 / outpatient-v1）。
 *
 * <p>字段固定为三项：名称（必填自由文本）、编码（可选）、是否主要诊断。
 * 规范化规则由 {@code MedicalRecordHasher.normalizeDiagnoses(...)} 统一执行，
 * 哈希与版本快照共用同一份规范化结果。
 */
@Data
public class MedicalRecordDiagnosis implements Serializable {
    private static final long serialVersionUID = 1L;

    /** 诊断名称（必填自由文本） */
    private String diagnosisName;
    /** 诊断编码（可选，如 ICD-10；字典未命中时可为空） */
    private String diagnosisCode;
    /** 是否主要诊断 */
    private Boolean primary;
}

