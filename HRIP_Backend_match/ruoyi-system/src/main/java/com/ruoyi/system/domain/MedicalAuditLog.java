package com.ruoyi.system.domain;

import lombok.Data;

import java.io.Serializable;
import java.util.Date;

/**
 * 医疗安全审计日志（T8）。
 *
 * <p>只落「谁、什么角色、对哪类资源、做了什么动作、结果如何」这类结构化字段；
 * <b>不落</b>病历正文、明文密码、验证码。actor 在写入前已脱敏（见
 * {@code MedicalAuditService#maskName}），查询接口也就不会把明文姓名吐回去。
 */
@Data
public class MedicalAuditLog implements Serializable {
    private static final long serialVersionUID = 1L;

    private Long id;
    /** 动作，例如 LOGIN / SENSITIVE_VIEW / ADMIN_WRITE / ACCESS_DENIED */
    private String action;
    /** 操作者（已脱敏） */
    private String actor;
    /** #125：操作者认证主体 sys_user_id（仅作可见性匹配，不返回给前端）；旧审计行可为空。 */
    private Long actorSysUserId;
    /** 操作者角色：patient / doctor / admin */
    private String role;
    /** 资源标识，例如 record:12 / hospital:3；不携带业务正文 */
    private String resource;
    /** 管理写操作的具体动作，例如 UPDATE_HOSPITAL */
    private String operation;
    /** 结果：SUCCESS / FAILURE */
    private String result;
    private Date createdAt;
}
