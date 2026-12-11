package com.ruoyi.system.domain;

import lombok.Data;

import java.io.Serializable;
import java.sql.Timestamp;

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

    private Long id;
    private Long patientId;
    private Long doctorId;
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
    private String status;
    private Integer versionNo;
    private String contentHash;
    private String createBy;
    private String updateBy;
    private Timestamp createdAt;
    private Timestamp updatedAt;
}
