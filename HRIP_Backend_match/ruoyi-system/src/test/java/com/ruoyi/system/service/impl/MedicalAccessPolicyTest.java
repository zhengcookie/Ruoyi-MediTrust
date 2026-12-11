package com.ruoyi.system.service.impl;

import com.ruoyi.system.service.MedicalAccessPolicy;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 权限矩阵不变量（issue #15 / AUTH-02、AUTH-03、IDOR-01 的规则层）。
 *
 * <p>这些断言是「谁能看谁的数据」的唯一真相来源：服务层只调用这里，
 * 因此这里错了就是全线错，必须逐条钉死。
 */
class MedicalAccessPolicyTest {

    @Test
    @DisplayName("患者只能看自己的预约与病历")
    void patientSeesOnlyOwnData() {
        assertTrue(MedicalAccessPolicy.canViewAppointment("patient", "张三", "张三", "李医生"));
        assertFalse(MedicalAccessPolicy.canViewAppointment("patient", "张三", "李四", "李医生"));
        assertTrue(MedicalAccessPolicy.canViewMedicalRecord("patient", "张三", "张三", "李医生"));
        assertFalse(MedicalAccessPolicy.canViewMedicalRecord("patient", "张三", "李四", "李医生"));
    }

    @Test
    @DisplayName("患者不能写病历")
    void patientCannotWriteRecord() {
        assertFalse(MedicalAccessPolicy.canWriteMedicalRecord("patient", "张三", "张三"));
        assertFalse(MedicalAccessPolicy.canCreateMedicalRecord("patient", "张三", "张三"));
    }

    @Test
    @DisplayName("医生只能看/改自己主治的预约与病历")
    void doctorSeesOnlyOwnPatients() {
        assertTrue(MedicalAccessPolicy.canViewAppointment("doctor", "李医生", "张三", "李医生"));
        assertFalse(MedicalAccessPolicy.canViewAppointment("doctor", "李医生", "张三", "王医生"));
        assertTrue(MedicalAccessPolicy.canWriteMedicalRecord("doctor", "李医生", "李医生"));
        assertFalse(MedicalAccessPolicy.canWriteMedicalRecord("doctor", "李医生", "王医生"));
        assertFalse(MedicalAccessPolicy.canViewMedicalRecord("doctor", "李医生", "张三", "王医生"));
    }

    @Test
    @DisplayName("管理员默认不能读病历正文（Q4 最小权限）")
    void adminCannotReadRecordBody() {
        assertFalse(MedicalAccessPolicy.canViewMedicalRecord("admin", "管理员", "张三", "李医生"));
        assertFalse(MedicalAccessPolicy.canViewAppointment("admin", "管理员", "张三", "李医生"));
        assertFalse(MedicalAccessPolicy.canWriteMedicalRecord("admin", "管理员", "李医生"));
        // 但元数据类可以看
        assertTrue(MedicalAccessPolicy.canViewChainMetadata("admin"));
        assertTrue(MedicalAccessPolicy.canListDirectory("admin"));
    }

    @Test
    @DisplayName("姓名缺失时一律不放行（避免 null == null 误判）")
    void nullNamesNeverPass() {
        assertFalse(MedicalAccessPolicy.sameName(null, null));
        assertFalse(MedicalAccessPolicy.sameName(null, "张三"));
        assertFalse(MedicalAccessPolicy.canViewMedicalRecord("patient", null, null, "李医生"));
        assertFalse(MedicalAccessPolicy.canViewMedicalRecord("doctor", "李医生", "张三", null));
    }

    @Test
    @DisplayName("未知角色与姓名空白/大小写差异的处理")
    void unknownRoleAndWhitespace() {
        assertFalse(MedicalAccessPolicy.canViewMedicalRecord("guest", "张三", "张三", "李医生"));
        assertFalse(MedicalAccessPolicy.isKnownRole("guest"));
        assertTrue(MedicalAccessPolicy.isKnownRole("patient"));
        // 姓名去空白、忽略大小写（历史数据里有前后空格）
        assertTrue(MedicalAccessPolicy.sameName(" 张三 ", "张三"));
        assertTrue(MedicalAccessPolicy.sameName("Li Doctor", "li doctor"));
    }
}
