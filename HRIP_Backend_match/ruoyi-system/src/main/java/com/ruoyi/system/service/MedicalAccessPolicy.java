package com.ruoyi.system.service;

import com.ruoyi.system.domain.MedicalRecord;

/**
 * 医疗数据访问策略（纯函数，无 Spring 依赖，便于单测锁定规则）。
 *
 * <p>T2 起归属判定只认稳定 ID（info.id），不再比较姓名：
 * 姓名是展示快照，可能重名、可能改；拿姓名做鉴权等于把两个人的数据放在一个桶里。
 * 历史行由 sql/upgrade_t2_medical_model.sql 回填 ID，未回填（ID 为 null）一律不放行。
 *
 * <p>权限矩阵：
 * <ul>
 *   <li>患者：本人档案、本人预约、本人病历、本人病历的授权管理</li>
 *   <li>医生：本人档案、挂给本人的预约、本人主治的病历、被显式授权查看的病历</li>
 *   <li>管理员：用户/角色/机构/科室/审计/链状态等元数据；默认不可读病历正文</li>
 * </ul>
 */
public final class MedicalAccessPolicy {

    public static final String ROLE_PATIENT = "patient";
    public static final String ROLE_DOCTOR = "doctor";
    public static final String ROLE_ADMIN = "admin";

    private MedicalAccessPolicy() {
    }

    /** 是否是可识别的医疗角色 */
    public static boolean isKnownRole(String role) {
        return ROLE_PATIENT.equals(role) || ROLE_DOCTOR.equals(role) || ROLE_ADMIN.equals(role);
    }

    /** 查看预约：患者看自己的、医生看挂给自己的、管理员不看正文（列表仅元数据） */
    public static boolean canViewAppointment(String role, Long currentInfoId, Long patientId, Long doctorId) {
        if (ROLE_ADMIN.equals(role)) {
            return false;
        }
        if (ROLE_PATIENT.equals(role)) {
            return sameId(currentInfoId, patientId);
        }
        if (ROLE_DOCTOR.equals(role)) {
            return sameId(currentInfoId, doctorId);
        }
        return false;
    }

    /** 管理（修改/完成/删除）预约：只有归属方可以 */
    public static boolean canManageAppointment(String role, Long currentInfoId, Long patientId, Long doctorId) {
        return canViewAppointment(role, currentInfoId, patientId, doctorId);
    }

    /**
     * 查看病历正文。
     *
     * @param authorized 是否有患者对该医生的有效显式授权（medical_record_authorization）
     */
    public static boolean canViewMedicalRecord(String role, Long currentInfoId, Long patientId, Long doctorId,
                                               boolean authorized) {
        if (ROLE_ADMIN.equals(role)) {
            // 管理员默认不可读正文；将来做破窗需单独审计通道，不在默认策略里放开
            return false;
        }
        if (ROLE_PATIENT.equals(role)) {
            return sameId(currentInfoId, patientId);
        }
        if (ROLE_DOCTOR.equals(role)) {
            // authorized 由服务层按「当前医生 + 该病历」精确查询后传入，不能只看布尔值来源
            return sameId(currentInfoId, doctorId) || (authorized && currentInfoId != null);
        }
        return false;
    }

    /** 写病历（新建/更新/完成/删除）：仅主治医生本人，且病历仍处于草稿态 */
    public static boolean canWriteMedicalRecord(String role, Long currentInfoId, Long doctorId, String status) {
        return ROLE_DOCTOR.equals(role) && sameId(currentInfoId, doctorId) && isEditableStatus(status);
    }

    /** 新建病历时，主治医生必须是自己 */
    public static boolean canCreateMedicalRecord(String role, Long currentInfoId, Long doctorId) {
        return ROLE_DOCTOR.equals(role) && sameId(currentInfoId, doctorId);
    }

    /** 患者把自己的病历授权给医生（只能授权自己的病历） */
    public static boolean canGrantAuthorization(String role, Long currentInfoId, Long recordPatientId) {
        return ROLE_PATIENT.equals(role) && sameId(currentInfoId, recordPatientId);
    }

    /** 撤销授权与授予同权：只有病历所属患者可以撤销 */
    public static boolean canRevokeAuthorization(String role, Long currentInfoId, Long recordPatientId) {
        return canGrantAuthorization(role, currentInfoId, recordPatientId);
    }

    /** 草稿态才可编辑；COMPLETED/SIGNED/EVIDENCED/VOID 均为只读留痕 */
    public static boolean isEditableStatus(String status) {
        return MedicalRecord.STATUS_DRAFT.equals(status);
    }

    /** 医生/患者名单属于协作所需的最小元数据，管理员也可读 */
    public static boolean canListDirectory(String role) {
        return isKnownRole(role);
    }

    /** 统计视图：患者/医生/管理员均可，但只看得到自己范围内的数字 */
    public static boolean canViewStatistics(String role) {
        return isKnownRole(role);
    }

    /** 链上状态等运行元数据 */
    public static boolean canViewChainMetadata(String role) {
        return isKnownRole(role);
    }

    /** ID 比较：null 一律不相等（防止 null == null 误放行） */
    public static boolean sameId(Long a, Long b) {
        return a != null && a.equals(b);
    }
}
