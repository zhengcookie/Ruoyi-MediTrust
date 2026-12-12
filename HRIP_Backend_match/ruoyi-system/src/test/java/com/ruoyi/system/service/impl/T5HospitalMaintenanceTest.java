package com.ruoyi.system.service.impl;

import com.alibaba.fastjson2.JSONObject;
import com.ruoyi.system.domain.Department;
import com.ruoyi.system.domain.Hospital;
import com.ruoyi.system.domain.MedicalUserProfile;
import com.ruoyi.system.mapper.AppointmentsMapper;
import com.ruoyi.system.mapper.DepartmentMapper;
import com.ruoyi.system.mapper.HospitalMapper;
import com.ruoyi.system.mapper.InfoMapper;
import com.ruoyi.system.mapper.MedicalRecordAuthorizationMapper;
import com.ruoyi.system.mapper.MedicalRecordMapper;
import com.ruoyi.system.mapper.MedicalRecordVersionMapper;
import com.ruoyi.system.mapper.MedicalUserProfileMapper;
import com.ruoyi.system.mapper.SysUserMapper;
import com.ruoyi.system.service.IMedicalIdentityService;
import com.ruoyi.system.service.MedicalAuditService;
import com.ruoyi.system.service.VerificationCodeService;
import org.fisco.bcos.sdk.client.Client;
import org.fisco.bcos.sdk.crypto.keypair.CryptoKeyPair;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.lang.reflect.Field;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * T5 机构字典维护：医院/科室的编辑与启停。
 *
 * <p>票 #20 的判据里，「非 admin 403」在仓库里测不到 {@code @PreAuthorize}
 * （没有 MockMvc / spring-security-test / @SpringBootTest，见 ruoyi-system/pom.xml:30-62）。
 * 既有做法是把同一条规则在服务层再实现一遍再测它 —— 本类测的就是
 * {@code BlockServiceImpl} 里 {@code requireAdmin} 这条镜像规则，
 * 控制器上的 {@code @PreAuthorize("@ss.hasRole('admin')")} 只能靠代码评审保证。
 */
@ExtendWith(MockitoExtension.class)
class T5HospitalMaintenanceTest {

    @Mock private InfoMapper infoMapper;
    @Mock private AppointmentsMapper appointmentsMapper;
    @Mock private MedicalRecordMapper medicalRecordMapper;
    @Mock private MedicalUserProfileMapper profileMapper;
    @Mock private SysUserMapper sysUserMapper;
    @Mock private IMedicalIdentityService identityService;
    @Mock private VerificationCodeService verificationCodeService;
    @Mock private MedicalAuditService auditService;
    @Mock private HospitalMapper hospitalMapper;
    @Mock private DepartmentMapper departmentMapper;
    @Mock private MedicalRecordAuthorizationMapper authorizationMapper;
    @Mock private MedicalRecordVersionMapper versionMapper;
    @Mock private Client client;
    @Mock private CryptoKeyPair cryptoKeyPair;

    private BlockServiceImpl svc;

    @BeforeEach
    void setUp() throws Exception {
        svc = new BlockServiceImpl();
        set("infoMapper", infoMapper);
        set("appointmentsMapper", appointmentsMapper);
        set("medicalRecordMapper", medicalRecordMapper);
        set("profileMapper", profileMapper);
        set("sysUserMapper", sysUserMapper);
        set("identityService", identityService);
        set("verificationCodeService", verificationCodeService);
        set("auditService", auditService);
        set("hospitalMapper", hospitalMapper);
        set("departmentMapper", departmentMapper);
        set("authorizationMapper", authorizationMapper);
        set("versionMapper", versionMapper);
        set("client", client);
        set("cryptoKeyPair", cryptoKeyPair);
        set("contractAddress", "0x0");
    }

    private void set(String name, Object value) throws Exception {
        Field field = BlockServiceImpl.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(svc, value);
    }

    private MedicalUserProfile profile(String role) {
        MedicalUserProfile p = new MedicalUserProfile();
        p.setSysUserId(7L);
        p.setInfoId(3L);
        p.setMedicalRole(role);
        p.setRealName("王管理");
        p.setStatus("0");
        return p;
    }

    private Hospital hospital(long id, String name, String code, String status, int sortNo) {
        Hospital h = new Hospital();
        h.setId(id);
        h.setHospitalName(name);
        h.setHospitalCode(code);
        h.setStatus(status);
        h.setSortNo(sortNo);
        return h;
    }

    private Department department(long id, long hospitalId, String name, String status, int sortNo) {
        Department d = new Department();
        d.setId(id);
        d.setHospitalId(hospitalId);
        d.setDepartmentName(name);
        d.setStatus(status);
        d.setSortNo(sortNo);
        return d;
    }

    // ------------------------------------------------------------------
    // 编辑医院
    // ------------------------------------------------------------------

    @Test
    @DisplayName("T5: 管理员编辑医院（改名/改编码/改排序）落库并写审计")
    void updateHospitalByAdmin() {
        when(identityService.currentProfile()).thenReturn(profile("admin"));
        when(hospitalMapper.selectById(10L)).thenReturn(hospital(10L, "第一医院", "H001", "0", 1));
        when(hospitalMapper.selectByName("第二医院")).thenReturn(null);

        Hospital request = hospital(10L, "第二医院", "H002", "0", 5);
        JSONObject out = svc.updateHospital(request);

        assertEquals(200, out.getIntValue("code"), "实际: " + out);
        verify(hospitalMapper).updateHospital(argThat(h ->
                Long.valueOf(10L).equals(h.getId())
                        && "第二医院".equals(h.getHospitalName())
                        && "H002".equals(h.getHospitalCode())
                        && Integer.valueOf(5).equals(h.getSortNo())
                        && "王管理".equals(h.getUpdateBy())));
        verify(auditService).adminWrite(eq("admin"), eq("王管理"), eq("UPDATE_HOSPITAL"), eq("hospital:10"));
    }

    @Test
    @DisplayName("T5: 非管理员编辑医院被拒（403）且不写库")
    void updateHospitalRejectsNonAdmin() {
        when(identityService.currentProfile()).thenReturn(profile("doctor"));

        JSONObject out = svc.updateHospital(hospital(10L, "第二医院", null, "0", 1));

        assertEquals(403, out.getIntValue("code"), "实际: " + out);
        verify(hospitalMapper, never()).updateHospital(any());
    }

    @Test
    @DisplayName("T5: 医院改名撞上已存在的医院名时拒绝")
    void updateHospitalRejectsDuplicateName() {
        when(identityService.currentProfile()).thenReturn(profile("admin"));
        when(hospitalMapper.selectById(10L)).thenReturn(hospital(10L, "第一医院", "H001", "0", 1));
        when(hospitalMapper.selectByName("第二医院")).thenReturn(hospital(11L, "第二医院", "H009", "0", 2));

        JSONObject out = svc.updateHospital(hospital(10L, "第二医院", null, "0", 1));

        assertEquals(400, out.getIntValue("code"), "实际: " + out);
        verify(hospitalMapper, never()).updateHospital(any());
    }

    @Test
    @DisplayName("T5: 编辑不存在的医院返回 404")
    void updateHospitalNotFound() {
        when(identityService.currentProfile()).thenReturn(profile("admin"));
        when(hospitalMapper.selectById(99L)).thenReturn(null);

        JSONObject out = svc.updateHospital(hospital(99L, "第二医院", null, "0", 1));

        assertEquals(404, out.getIntValue("code"), "实际: " + out);
        verify(hospitalMapper, never()).updateHospital(any());
    }

    @Test
    @DisplayName("T5: 编辑接口不负责启停 —— 客户端夹带 status 会被忽略")
    void updateHospitalIgnoresStatus() {
        when(identityService.currentProfile()).thenReturn(profile("admin"));
        when(hospitalMapper.selectById(10L)).thenReturn(hospital(10L, "第一医院", "H001", "0", 1));

        JSONObject out = svc.updateHospital(hospital(10L, "第一医院", "H001", "1", 1));

        assertEquals(200, out.getIntValue("code"), "实际: " + out);
        verify(hospitalMapper, never()).updateHospital(argThat(h -> h.getStatus() != null));
    }

    // ------------------------------------------------------------------
    // 医院启停
    // ------------------------------------------------------------------

    @Test
    @DisplayName("T5: 管理员停用医院写 status=1 并写审计")
    void disableHospital() {
        when(identityService.currentProfile()).thenReturn(profile("admin"));
        when(hospitalMapper.selectById(10L)).thenReturn(hospital(10L, "第一医院", "H001", "0", 1));

        JSONObject out = svc.changeHospitalStatus(10L, "1");

        assertEquals(200, out.getIntValue("code"), "实际: " + out);
        verify(hospitalMapper).updateHospital(argThat(h ->
                Long.valueOf(10L).equals(h.getId()) && "1".equals(h.getStatus())));
        verify(auditService).adminWrite(eq("admin"), eq("王管理"), eq("DISABLE_HOSPITAL"), eq("hospital:10"));
    }

    @Test
    @DisplayName("T5: 重复停用是幂等的（第二次不再写库，仍返回 200）")
    void disableHospitalIsIdempotent() {
        when(identityService.currentProfile()).thenReturn(profile("admin"));
        when(hospitalMapper.selectById(10L)).thenReturn(hospital(10L, "第一医院", "H001", "1", 1));

        JSONObject out = svc.changeHospitalStatus(10L, "1");

        assertEquals(200, out.getIntValue("code"), "实际: " + out);
        verify(hospitalMapper, never()).updateHospital(any());
    }

    @Test
    @DisplayName("T5: 非法状态值被拒（只接受 0/1）")
    void changeHospitalStatusRejectsBadValue() {
        when(identityService.currentProfile()).thenReturn(profile("admin"));

        JSONObject out = svc.changeHospitalStatus(10L, "9");

        assertEquals(400, out.getIntValue("code"), "实际: " + out);
        verify(hospitalMapper, never()).updateHospital(any());
    }

    @Test
    @DisplayName("T5: 非管理员启停医院被拒（403）且不写库")
    void changeHospitalStatusRejectsNonAdmin() {
        when(identityService.currentProfile()).thenReturn(profile("patient"));

        JSONObject out = svc.changeHospitalStatus(10L, "1");

        assertEquals(403, out.getIntValue("code"), "实际: " + out);
        verify(hospitalMapper, never()).updateHospital(any());
    }

    @Test
    @DisplayName("T5: 启停只动字典表，不触碰预约/病历（历史快照与 ID 不受影响）")
    void changeHospitalStatusDoesNotTouchHistory() {
        when(identityService.currentProfile()).thenReturn(profile("admin"));
        when(hospitalMapper.selectById(10L)).thenReturn(hospital(10L, "第一医院", "H001", "0", 1));

        svc.changeHospitalStatus(10L, "1");

        verify(appointmentsMapper, never()).updateAppointment(any());
        verify(medicalRecordMapper, never()).updateMedicalRecord(any());
    }

    // ------------------------------------------------------------------
    // 科室编辑与启停
    // ------------------------------------------------------------------

    @Test
    @DisplayName("T5: 管理员编辑科室（改名/改编码/改排序）落库并写审计")
    void updateDepartmentByAdmin() {
        when(identityService.currentProfile()).thenReturn(profile("admin"));
        when(departmentMapper.selectById(20L)).thenReturn(department(20L, 10L, "内科", "0", 1));
        when(departmentMapper.selectByHospitalAndName(10L, "外科")).thenReturn(null);

        Department request = department(20L, 10L, "外科", "0", 3);
        request.setDepartmentCode("D002");
        JSONObject out = svc.updateDepartment(request);

        assertEquals(200, out.getIntValue("code"), "实际: " + out);
        verify(departmentMapper).updateDepartment(argThat(d ->
                Long.valueOf(20L).equals(d.getId())
                        && "外科".equals(d.getDepartmentName())
                        && "D002".equals(d.getDepartmentCode())
                        && Integer.valueOf(3).equals(d.getSortNo())
                        && "王管理".equals(d.getUpdateBy())));
        verify(auditService).adminWrite(eq("admin"), eq("王管理"), eq("UPDATE_DEPARTMENT"), eq("department:20"));
    }

    @Test
    @DisplayName("T5: 非管理员编辑科室被拒（403）且不写库")
    void updateDepartmentRejectsNonAdmin() {
        when(identityService.currentProfile()).thenReturn(profile("doctor"));

        JSONObject out = svc.updateDepartment(department(20L, 10L, "外科", "0", 1));

        assertEquals(403, out.getIntValue("code"), "实际: " + out);
        verify(departmentMapper, never()).updateDepartment(any());
    }

    @Test
    @DisplayName("T5: 科室改名撞上同院同名科室时拒绝")
    void updateDepartmentRejectsDuplicateName() {
        when(identityService.currentProfile()).thenReturn(profile("admin"));
        when(departmentMapper.selectById(20L)).thenReturn(department(20L, 10L, "内科", "0", 1));
        when(departmentMapper.selectByHospitalAndName(10L, "外科")).thenReturn(department(21L, 10L, "外科", "0", 2));

        JSONObject out = svc.updateDepartment(department(20L, 10L, "外科", "0", 1));

        assertEquals(400, out.getIntValue("code"), "实际: " + out);
        verify(departmentMapper, never()).updateDepartment(any());
    }

    @Test
    @DisplayName("T5: 管理员停用科室写 status=1 并写审计")
    void disableDepartment() {
        when(identityService.currentProfile()).thenReturn(profile("admin"));
        when(departmentMapper.selectById(20L)).thenReturn(department(20L, 10L, "内科", "0", 1));

        JSONObject out = svc.changeDepartmentStatus(20L, "1");

        assertEquals(200, out.getIntValue("code"), "实际: " + out);
        verify(departmentMapper).updateDepartment(argThat(d ->
                Long.valueOf(20L).equals(d.getId()) && "1".equals(d.getStatus())));
        verify(auditService).adminWrite(eq("admin"), eq("王管理"), eq("DISABLE_DEPARTMENT"), eq("department:20"));
    }

    @Test
    @DisplayName("T5: 重复停用科室幂等（不重复写库）")
    void disableDepartmentIsIdempotent() {
        when(identityService.currentProfile()).thenReturn(profile("admin"));
        when(departmentMapper.selectById(20L)).thenReturn(department(20L, 10L, "内科", "1", 1));

        JSONObject out = svc.changeDepartmentStatus(20L, "1");

        assertEquals(200, out.getIntValue("code"), "实际: " + out);
        verify(departmentMapper, never()).updateDepartment(any());
    }

    @Test
    @DisplayName("T5: 非管理员启停科室被拒（403）且不写库")
    void changeDepartmentStatusRejectsNonAdmin() {
        when(identityService.currentProfile()).thenReturn(profile("patient"));

        JSONObject out = svc.changeDepartmentStatus(20L, "1");

        assertEquals(403, out.getIntValue("code"), "实际: " + out);
        verify(departmentMapper, never()).updateDepartment(any());
    }

    @Test
    @DisplayName("T5: 启用已停用医院/科室（0 也走同一条幂等路径）")
    void enableHospitalAndDepartment() {
        when(identityService.currentProfile()).thenReturn(profile("admin"));
        when(hospitalMapper.selectById(10L)).thenReturn(hospital(10L, "第一医院", "H001", "1", 1));
        when(departmentMapper.selectById(20L)).thenReturn(department(20L, 10L, "内科", "1", 1));

        assertEquals(200, svc.changeHospitalStatus(10L, "0").getIntValue("code"));
        assertEquals(200, svc.changeDepartmentStatus(20L, "0").getIntValue("code"));
        verify(hospitalMapper).updateHospital(argThat(h -> "0".equals(h.getStatus())));
        verify(departmentMapper).updateDepartment(argThat(d -> "0".equals(d.getStatus())));
    }

    @Test
    @DisplayName("T5: 停用项从患者端下拉消失，但管理台视图仍可见（可重新启用）")
    void disabledItemsHiddenFromPatientButVisibleToAdmin() {
        when(identityService.currentProfile()).thenReturn(profile("admin"));
        // 患者端：selectAll 的 SQL 自带 status = '0'（HospitalMapper.xml:29-33）
        when(hospitalMapper.selectAll()).thenReturn(Collections.singletonList(
                hospital(10L, "第一医院", "H001", "0", 1)));
        // 患者端按医院查科室前，先确认这家医院自己是启用状态（停用医院的科室不应出现）
        when(hospitalMapper.selectById(10L)).thenReturn(hospital(10L, "第一医院", "H001", "0", 1));
        when(departmentMapper.selectByHospital(10L)).thenReturn(Collections.singletonList(
                department(20L, 10L, "内科", "0", 1)));
        // 管理台：不过滤状态，才能看到停用项
        when(hospitalMapper.selectAllIncludingDisabled()).thenReturn(
                java.util.Arrays.asList(
                        hospital(10L, "第一医院", "H001", "0", 1),
                        hospital(11L, "停用医院", "H002", "1", 2)));
        when(departmentMapper.selectAllIncludingDisabled(10L)).thenReturn(
                java.util.Arrays.asList(
                        department(20L, 10L, "内科", "0", 1),
                        department(21L, 10L, "停用科室", "1", 2)));

        assertEquals(1, svc.getHospitals().size(), "患者端只应看到启用中的医院");
        assertEquals(1, svc.getDepartments(10L).size(), "患者端只应看到启用中的科室");
        assertEquals(2, svc.getHospitalsForAdmin().size(), "管理台要能看到停用医院才能重新启用");
        assertEquals(2, svc.getDepartmentsForAdmin(10L).size(), "管理台要能看到停用科室才能重新启用");
    }

    @Test
    @DisplayName("T5: 指定停用医院时患者端查不到任何科室，也不再查科室表")
    void disabledHospitalYieldsNoDepartments() {
        when(hospitalMapper.selectById(11L)).thenReturn(hospital(11L, "停用医院", "H002", "1", 2));

        assertEquals(0, svc.getDepartments(11L).size(), "停用医院的科室不应出现在患者挂号下拉");
        verify(departmentMapper, never()).selectByHospital(any());
    }

    @Test
    @DisplayName("T5: 非管理员读管理台字典视图被拒且留痕")
    void adminDictionaryViewRejectsNonAdmin() {
        when(identityService.currentProfile()).thenReturn(profile("patient"));

        assertEquals(0, svc.getHospitalsForAdmin().size());
        assertEquals(0, svc.getDepartmentsForAdmin(10L).size());
        verify(auditService, org.mockito.Mockito.atLeastOnce())
                .accessDenied(eq("patient"), anyString(), anyString());
        verify(hospitalMapper, never()).selectAllIncludingDisabled();
    }
}
