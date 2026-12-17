package com.ruoyi.system.domain;

import lombok.Data;

import java.io.Serializable;
import java.sql.Timestamp;
import java.util.List;

/**
 * 病历。
 *
 * <p>T2 起以稳定 ID（patient_id / doctor_id / hospital_id / department_id / appointment_id）做归属与来源校验；
 * 姓名仅作为历史展示快照。每次写入都推进 version_no 并写 medical_record_version。
 */
@Data
public class MedicalRecord implements Serializable {
    private static final long serialVersionUID = 1L;

    public static final String STATUS_DRAFT = "DRAFT";
    public static final String STATUS_COMPLETED = "COMPLETED";
    public static final String STATUS_SIGNED = "SIGNED";
    public static final String STATUS_EVIDENCED = "EVIDENCED";
    public static final String STATUS_VOID = "VOID";

    /** #85 首版固定门诊模板版本；旧病历为 null。 */
    public static final String TEMPLATE_OUTPATIENT_V1 = "outpatient-v1";
    public static final int MAX_DIAGNOSES = 10;

    private Long id;
    private Long patientId;
    private Long doctorId;
    /** issue #61 归属主键：认证主体（sys_user.user_id）；patient_id / doctor_id 降级为 legacy info 域快照 */
    private Long patientSysUserId;
    private Long doctorSysUserId;
    private Long hospitalId;
    private Long departmentId;
    private Long appointmentId;
    private String patientName;
    private String doctorName;
    private String hospitalName;
    private String department;
    private String registrationInfo;
    private String pastMedicalHistory;
    private String currentMedicalHistory;
    /** 结构化诊断列表（有序，最多 10 条）。NULL=旧病历未迁移字段；新草稿可为空列表。 */
    private List<MedicalRecordDiagnosis> diagnoses;
    /** 模板版本：新写入固定 outpatient-v1；旧病历为 NULL。 */
    private String templateVersion;
    private String status;
    private Integer versionNo;
    private String contentHash;
    private String createBy;
    private String updateBy;
    private Timestamp createdAt;
    private Timestamp updatedAt;
}
