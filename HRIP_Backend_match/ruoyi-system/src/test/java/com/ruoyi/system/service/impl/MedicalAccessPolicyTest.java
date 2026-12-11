package com.ruoyi.system.service.impl;

import com.ruoyi.system.domain.MedicalRecord;
import com.ruoyi.system.service.MedicalAccessPolicy;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 权限矩阵不变量（issue #15 / AUTH-02、AUTH-03、IDOR-01 的规则层）。
 *
 * <p>T2 起归属判定只认稳定 ID（patientId / doctorId），不再按姓名比较：
 * 姓名字段只是快照，同名用户不再是同一个人。这里逐条钉死规则。
 */
class MedicalAccessPolicyTest {

    private static final Long PATIENT_A = 3L;
    private static final Long PATIENT_B = 4L;
    private static final Long DOCTOR_A = 5L;
    private static final Long DOCTOR_B = 6L;

    @Test
    @DisplayName("患者只能看自己的预约与病历")
    void patientSeesOnlyOwnData() {
        assertTrue(MedicalAccessPolicy.canViewAppointment("patient", PATIENT_A, PATIENT_A, DOCTOR_A));
        assertFalse(MedicalAccessPolicy.canViewAppointment("patient", PATIENT_A, PATIENT_B, DOCTOR_A));

        assertTrue(MedicalAccessPolicy.canViewMedicalRecord("patient", PATIENT_A, PATIENT_A, DOCTOR_A, false));
        assertFalse(MedicalAccessPolicy.canViewMedicalRecord("patient", PATIENT_A, PATIENT_B, DOCTOR_A, false));
    }

    @Test
    @DisplayName("患者不能写病历（即便他同时是别人授权的对象）")
    void patientCannotWriteRecord() {
        assertFalse(MedicalAccessPolicy.canWriteMedicalRecord("patient", PATIENT_A, PATIENT_A,
                MedicalRecord.STATUS_DRAFT));
        assertFalse(MedicalAccessPolicy.canCreateMedicalRecord("patient", PATIENT_A, PATIENT_A));
        // 患者本来就是病历归属方，也不能给自己授权
        assertFalse(MedicalAccessPolicy.canGrantAuthorization("patient", PATIENT_B, PATIENT_A));
        assertTrue(MedicalAccessPolicy.canGrantAuthorization("patient", PATIENT_A, PATIENT_A));
    }

    @Test
    @DisplayName("医生只能看/改自己主治的预约与病历")
    void doctorSeesOnlyOwnPatients() {
        assertTrue(MedicalAccessPolicy.canViewAppointment("doctor", DOCTOR_A, PATIENT_A, DOCTOR_A));
        assertFalse(MedicalAccessPolicy.canViewAppointment("doctor", DOCTOR_A, PATIENT_A, DOCTOR_B));

        assertTrue(MedicalAccessPolicy.canWriteMedicalRecord("doctor", DOCTOR_A, DOCTOR_A,
                MedicalRecord.STATUS_DRAFT));
        assertFalse(MedicalAccessPolicy.canWriteMedicalRecord("doctor", DOCTOR_A, DOCTOR_B,
                MedicalRecord.STATUS_DRAFT));
        assertFalse(MedicalAccessPolicy.canViewMedicalRecord("doctor", DOCTOR_A, PATIENT_A, DOCTOR_B, false));
    }

    @Test
    @DisplayName("显式授权让非主治医生可读，但仍不可写")
    void grantedDoctorCanReadButNotWrite() {
        assertTrue(MedicalAccessPolicy.canViewMedicalRecord("doctor", DOCTOR_B, PATIENT_A, DOCTOR_A, true));
        assertFalse(MedicalAccessPolicy.canWriteMedicalRecord("doctor", DOCTOR_B, DOCTOR_A,
                MedicalRecord.STATUS_DRAFT));
        // 授权只对已存在病历有意义：当前身份必须有效
        assertFalse(MedicalAccessPolicy.canViewMedicalRecord("doctor", null, PATIENT_A, DOCTOR_A, true));
    }

    @Test
    @DisplayName("已完成/已作废的病历不可再编辑（版本不可篡改）")
    void onlyDraftIsEditable() {
        assertTrue(MedicalAccessPolicy.canWriteMedicalRecord("doctor", DOCTOR_A, DOCTOR_A,
                MedicalRecord.STATUS_DRAFT));
        assertFalse(MedicalAccessPolicy.canWriteMedicalRecord("doctor", DOCTOR_A, DOCTOR_A,
                MedicalRecord.STATUS_COMPLETED));
        assertFalse(MedicalAccessPolicy.canWriteMedicalRecord("doctor", DOCTOR_A, DOCTOR_A,
                MedicalRecord.STATUS_VOID));
        assertTrue(MedicalAccessPolicy.isEditableStatus(MedicalRecord.STATUS_DRAFT));
        assertFalse(MedicalAccessPolicy.isEditableStatus(null));
    }

    @Test
    @DisplayName("管理员默认不能读病历正文（Q4 最小权限）")
    void adminCannotReadRecordBody() {
        assertFalse(MedicalAccessPolicy.canViewMedicalRecord("admin", 1L, PATIENT_A, DOCTOR_A, true));
        assertFalse(MedicalAccessPolicy.canViewAppointment("admin", 1L, PATIENT_A, DOCTOR_A));
        assertFalse(MedicalAccessPolicy.canWriteMedicalRecord("admin", 1L, DOCTOR_A,
                MedicalRecord.STATUS_DRAFT));
        // 但元数据类可以看
        assertTrue(MedicalAccessPolicy.canViewChainMetadata("admin"));
        assertTrue(MedicalAccessPolicy.canListDirectory("admin"));
    }

    @Test
    @DisplayName("ID 缺失时一律不放行（避免 null == null 误判）")
    void nullIdsNeverPass() {
        assertFalse(MedicalAccessPolicy.sameId(null, null));
        assertFalse(MedicalAccessPolicy.sameId(null, PATIENT_A));
        assertFalse(MedicalAccessPolicy.canViewMedicalRecord("patient", null, null, DOCTOR_A, false));
        assertFalse(MedicalAccessPolicy.canViewMedicalRecord("doctor", DOCTOR_A, PATIENT_A, null, false));
        assertFalse(MedicalAccessPolicy.canViewAppointment("patient", null, PATIENT_A, DOCTOR_A));
        assertFalse(MedicalAccessPolicy.canViewAppointment("patient", PATIENT_A, null, DOCTOR_A));
        // 患者看自己的预约不需要医生 ID（预约归属方是患者本人）
        assertTrue(MedicalAccessPolicy.canViewAppointment("patient", PATIENT_A, PATIENT_A, null));
        // 医生看预约必须有医生 ID，缺失即拒绝
        assertFalse(MedicalAccessPolicy.canViewAppointment("doctor", DOCTOR_A, PATIENT_A, null));
    }

    @Test
    @DisplayName("未知角色不放行任何业务数据")
    void unknownRoleIsDenied() {
        assertFalse(MedicalAccessPolicy.canViewMedicalRecord("guest", PATIENT_A, PATIENT_A, DOCTOR_A, true));
        assertFalse(MedicalAccessPolicy.canViewAppointment("guest", PATIENT_A, PATIENT_A, DOCTOR_A));
        assertFalse(MedicalAccessPolicy.isKnownRole("guest"));
        assertTrue(MedicalAccessPolicy.isKnownRole("patient"));
        assertTrue(MedicalAccessPolicy.isKnownRole("doctor"));
        assertTrue(MedicalAccessPolicy.isKnownRole("admin"));
    }
}
