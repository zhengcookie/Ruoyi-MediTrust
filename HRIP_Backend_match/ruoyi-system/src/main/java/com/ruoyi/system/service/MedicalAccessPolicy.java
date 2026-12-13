package com.ruoyi.system.service;

import com.ruoyi.system.domain.MedicalActor;
import com.ruoyi.system.domain.MedicalRecord;

/**
 * 医疗数据访问策略（纯函数，无 Spring 依赖，便于单测锁定规则）。
 *
 * <p>issue #61 起归属判定只认认证主体 {@code sys_user.user_id}（{@code *_sys_user_id} 列），
 * 不再比较姓名，也不再用 {@code info.id} 判权：姓名是展示快照（可能重名、可能改），
 * {@code info.id} 只是医疗业务账号，都不是认证主体。历史行由
 * {@code sql/upgrade_t10_identity_seam.sql} 回填 sys_user 归属，未回填（ID 为 null）一律不放行。
 *
 * <p>权限矩阵：
 * <ul>
 *   <li>患者：本人档案、本人预约、本人病历、本人病历的授权管理</li>
 *   <li>医生：本人档案、挂给本人的预约、本人主治的病历、被显式授权查看的病历</li>
 *   <li>管理员：用户/角色/机构/科室/审计/链状态等元数据；默认不可读病历正文</li>
 * </ul>
 */
public final class MedicalAccessPolicy {

    /** 角色常量与 {@link MedicalActor} 同源，避免两套字符串各改各的 */
    public static final String ROLE_PATIENT = MedicalActor.ROLE_PATIENT;
    public static final String ROLE_DOCTOR = MedicalActor.ROLE_DOCTOR;
    public static final String ROLE_ADMIN = MedicalActor.ROLE_ADMIN;

    private MedicalAccessPolicy() {
    }

    /** 是否是可识别的医疗角色 */
    public static boolean isKnownRole(String role) {
        return ROLE_PATIENT.equals(role) || ROLE_DOCTOR.equals(role) || ROLE_ADMIN.equals(role);
    }

    /** 查看预约：患者看自己的、医生看挂给自己的、管理员不看正文（列表仅元数据） */
    public static boolean canViewAppointment(String role, Long currentSysUserId, Long patientSysUserId,
                                             Long doctorSysUserId) {
        if (ROLE_ADMIN.equals(role)) {
            return false;
        }
        if (ROLE_PATIENT.equals(role)) {
            return sameId(currentSysUserId, patientSysUserId);
        }
        if (ROLE_DOCTOR.equals(role)) {
            return sameId(currentSysUserId, doctorSysUserId);
        }
        return false;
    }

    /** 管理（修改/完成/删除）预约：只有归属方可以 */
    public static boolean canManageAppointment(String role, Long currentSysUserId, Long patientSysUserId,
                                               Long doctorSysUserId) {
        return canViewAppointment(role, currentSysUserId, patientSysUserId, doctorSysUserId);
    }

    /**
     * 查看病历正文。
     *
     * @param authorized 是否有患者对该医生的有效显式授权（medical_record_authorization）
     */
    public static boolean canViewMedicalRecord(String role, Long currentSysUserId, Long patientSysUserId,
                                               Long doctorSysUserId, boolean authorized) {
        if (ROLE_ADMIN.equals(role)) {
            // 管理员默认不可读正文；将来做破窗需单独审计通道，不在默认策略里放开
            return false;
        }
        if (ROLE_PATIENT.equals(role)) {
            return sameId(currentSysUserId, patientSysUserId);
        }
        if (ROLE_DOCTOR.equals(role)) {
            // authorized 由服务层按「当前医生 + 该病历」精确查询后传入，不能只看布尔值来源
            return sameId(currentSysUserId, doctorSysUserId) || (authorized && currentSysUserId != null);
        }
        return false;
    }

    /** 写病历（新建/更新/完成/删除）：仅主治医生本人，且病历仍处于草稿态 */
    public static boolean canWriteMedicalRecord(String role, Long currentSysUserId, Long doctorSysUserId,
                                                String status) {
        return ROLE_DOCTOR.equals(role) && sameId(currentSysUserId, doctorSysUserId) && isEditableStatus(status);
    }

    /** 新建病历时，主治医生必须是自己 */
    public static boolean canCreateMedicalRecord(String role, Long currentSysUserId, Long doctorSysUserId) {
        return ROLE_DOCTOR.equals(role) && sameId(currentSysUserId, doctorSysUserId);
    }

    /** 患者把自己的病历授权给医生（只能授权自己的病历） */
    public static boolean canGrantAuthorization(String role, Long currentSysUserId, Long recordPatientSysUserId) {
        return ROLE_PATIENT.equals(role) && sameId(currentSysUserId, recordPatientSysUserId);
    }

    /** 撤销授权与授予同权：只有病历所属患者可以撤销 */
    public static boolean canRevokeAuthorization(String role, Long currentSysUserId, Long recordPatientSysUserId) {
        return canGrantAuthorization(role, currentSysUserId, recordPatientSysUserId);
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
