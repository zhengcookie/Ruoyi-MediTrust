package com.ruoyi.system.domain;

import lombok.Data;

import java.io.Serializable;
import java.sql.Timestamp;

/**
 * 预约。
 *
 * <p>T2 起以稳定 ID（patient_id / doctor_id / hospital_id / department_id）做归属判定，
 * 姓名与机构名仅作为历史展示快照保留，不再参与鉴权。
 */
@Data
public class Appointments implements Serializable {
    private static final long serialVersionUID = 1L;

    public static final String STATUS_SCHEDULED = "SCHEDULED";
    public static final String STATUS_COMPLETED = "COMPLETED";
    public static final String STATUS_CANCELLED = "CANCELLED";

    private Long id;
    private Long patientId;
    private Long doctorId;
    /** issue #61 归属主键：认证主体（sys_user.user_id）；patient_id / doctor_id 降级为 legacy info 域快照 */
    private Long patientSysUserId;
    private Long doctorSysUserId;
    private Long hospitalId;
    private Long departmentId;
    private String patientName;
    private String doctorName;
    private String hospitalName;
    private String department;
    private String remark;
    private String status;
    private String createBy;
    private String updateBy;
    private Timestamp createdAt;
    private Timestamp updatedAt;
}
