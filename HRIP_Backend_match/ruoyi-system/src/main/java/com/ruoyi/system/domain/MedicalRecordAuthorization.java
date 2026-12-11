package com.ruoyi.system.domain;

import lombok.Data;

import java.io.Serializable;
import java.util.Date;

/**
 * 病历显式授权（T2）：患者把自己的某条病历授权给指定医生查看。
 *
 * <p>默认访问范围是「治疗关系」（主治医生本人），超出治疗关系的访问必须有一条本表记录。
 */
@Data
public class MedicalRecordAuthorization implements Serializable {
    private static final long serialVersionUID = 1L;

    public static final String STATUS_ACTIVE = "ACTIVE";
    public static final String STATUS_REVOKED = "REVOKED";
    public static final String STATUS_EXPIRED = "EXPIRED";

    private Long id;
    private Long recordId;
    private Long patientId;
    private Long doctorId;
    private Long grantedBy;
    private Date grantedAt;
    private Date expiresAt;
    private Date revokedAt;
    private String status;
    private String reason;
}
