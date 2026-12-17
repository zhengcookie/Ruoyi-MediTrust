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
    /** 患者 info.id（legacy 展示/对账映射，不用于授权判定） */
    private Long patientId;
    /** 被授权医生 info.id（legacy 展示/唯一键映射，不用于授权判定） */
    private Long doctorId;
    /** 操作者 info.id（legacy 审计快照） */
    private Long grantedBy;
    /** 患者 sys_user_id：授权判定主体（T10 身份缝之后唯一口径） */
    private Long patientSysUserId;
    /** 被授权医生 sys_user_id：selectActive/revoke/列表合并一律用这一列 */
    private Long doctorSysUserId;
    /** 操作者 sys_user_id */
    private Long grantedBySysUserId;
    private Date grantedAt;
    private Date expiresAt;
    private Date revokedAt;
    private String status;
    private String reason;
}
