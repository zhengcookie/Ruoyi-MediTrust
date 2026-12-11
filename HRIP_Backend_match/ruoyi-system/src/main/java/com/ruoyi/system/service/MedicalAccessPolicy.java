package com.ruoyi.system.service;

/**
 * 医疗数据访问策略（纯函数，无 Spring 依赖，便于单测锁定规则）。
 *
 * <p>T1 权限矩阵：
 * <ul>
 *   <li>患者：本人档案、本人预约、本人病历</li>
 *   <li>医生：本人档案、以本人为医生的预约、本人创建的病历</li>
 *   <li>管理员：用户/角色/机构/审计/链状态等元数据；默认不可读病历正文</li>
 * </ul>
 *
 * <p>当前归属判定基于历史表里的姓名快照（appointments.patient_name / doctor_name，
 * medical_record.patient_name / doctor_name）。等 T2 落到稳定 ID 后，这里换成 ID 比较即可，
 * 调用方语义不变。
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
    public static boolean canViewAppointment(String role, String realName, String patientName, String doctorName) {
        if (ROLE_ADMIN.equals(role)) {
            return false;
        }
        if (ROLE_PATIENT.equals(role)) {
            return sameName(realName, patientName);
        }
        if (ROLE_DOCTOR.equals(role)) {
            return sameName(realName, doctorName);
        }
        return false;
    }

    /** 管理（修改/完成/删除）预约：只有归属方可以 */
    public static boolean canManageAppointment(String role, String realName, String patientName, String doctorName) {
        return canViewAppointment(role, realName, patientName, doctorName);
    }

    /** 查看病历：患者看自己的、医生看自己作为主治医生的、管理员默认不可读正文 */
    public static boolean canViewMedicalRecord(String role, String realName, String patientName, String doctorName) {
        if (ROLE_ADMIN.equals(role)) {
            return false;
        }
        if (ROLE_PATIENT.equals(role)) {
            return sameName(realName, patientName);
        }
        if (ROLE_DOCTOR.equals(role)) {
            return sameName(realName, doctorName);
        }
        return false;
    }

    /** 写病历（新建/更新/完成/删除）：仅主治医生本人 */
    public static boolean canWriteMedicalRecord(String role, String realName, String doctorName) {
        return ROLE_DOCTOR.equals(role) && sameName(realName, doctorName);
    }

    /** 新建病历时，主治医生字段必须是自己 */
    public static boolean canCreateMedicalRecord(String role, String realName, String doctorName) {
        return canWriteMedicalRecord(role, realName, doctorName);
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

    /** 名字比较：去空白、忽略大小写，null 视为不相等（防止 null==null 误放行） */
    public static boolean sameName(String a, String b) {
        if (a == null || b == null) {
            return false;
        }
        return a.trim().equalsIgnoreCase(b.trim());
    }
}
