package com.ruoyi.system.service.impl;

import com.ruoyi.system.domain.MedicalActor;
import com.alibaba.fastjson2.JSONObject;
import com.ruoyi.system.domain.Appointments;
import com.ruoyi.system.domain.Info;
import com.ruoyi.system.domain.MedicalRecord;
import com.ruoyi.system.domain.MedicalRecordAuthorization;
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
import com.ruoyi.system.service.MedicalAuditService;
import com.ruoyi.system.service.blockchain.EvidenceReceiptProjection;
import com.ruoyi.system.service.blockchain.OnlineDemoAccessGate;
import com.ruoyi.system.service.MedicalActorResolver;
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
import java.math.BigInteger;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * T2 不变量：稳定 ID + 状态机 + 版本轨迹 + 显式授权。
 *
 * <p>这些断言锁住「谁的数据归谁」不再依赖姓名：
 * 同名用户、改名、客户端伪造 ID 都不应改变归属判定结果。
 */
@ExtendWith(MockitoExtension.class)
class T2MedicalModelTest {

    @Mock private InfoMapper infoMapper;
    @Mock private AppointmentsMapper appointmentsMapper;
    @Mock private MedicalRecordMapper medicalRecordMapper;
    @Mock private MedicalUserProfileMapper profileMapper;
    @Mock private SysUserMapper sysUserMapper;
    @Mock private MedicalActorResolver actorResolver;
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
        set("actorResolver", actorResolver);
        set("verificationCodeService", verificationCodeService);
        set("auditService", auditService);
        set("hospitalMapper", hospitalMapper);
        set("departmentMapper", departmentMapper);
        set("authorizationMapper", authorizationMapper);
        set("versionMapper", versionMapper);
        set("onlineDemoAccessGate", new OnlineDemoAccessGate(auditService, true));
        set("receiptProjection", new EvidenceReceiptProjection());
        set("client", client);
        set("cryptoKeyPair", cryptoKeyPair);
}

    private void set(String name, Object value) throws Exception {
        Field field = BlockServiceImpl.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(svc, value);
    }

    private MedicalUserProfile profile(long infoId, String role, String realName) {
        MedicalUserProfile p = new MedicalUserProfile();
        p.setSysUserId(infoId);
        p.setInfoId(infoId);
        p.setMedicalRole(role);
        p.setRealName(realName);
        p.setStatus("0");
        return p;
    }

    /** 目标医生档案：sys_user_id 与历史 info_id 刻意不同，证明授权按 sys_user_id 落库。 */
    private MedicalUserProfile doctorProfile(long infoId, long sysUserId, String realName) {
        MedicalUserProfile p = new MedicalUserProfile();
        p.setSysUserId(sysUserId);
        p.setInfoId(infoId);
        p.setMedicalRole("doctor");
        p.setRealName(realName);
        p.setStatus("0");
        return p;
    }

    private com.ruoyi.system.domain.MedicalRecordDiagnosis dx(String name, String code, Boolean primary) {
        com.ruoyi.system.domain.MedicalRecordDiagnosis d = new com.ruoyi.system.domain.MedicalRecordDiagnosis();
        d.setDiagnosisName(name);
        d.setDiagnosisCode(code);
        d.setPrimary(primary);
        return d;
    }

    private Info account(long id, String name, int userType) {
        Info info = new Info();
        info.setId(id);
        info.setName(name);
        info.setUserType(BigInteger.valueOf(userType));
        return info;
    }

    @Test
    @DisplayName("挂号：患者身份与 ID 由服务端强制，客户端传的 patientId 被忽略")
    void patientAppointmentForcesSelfIdentity() {
        when(actorResolver.current()).thenReturn(actor(3L, "patient", "张三"));
        com.ruoyi.system.domain.MedicalUserProfile doctorProfile = profile(5L, "doctor", "李医生");
        when(profileMapper.selectBySysUserId(5L)).thenReturn(doctorProfile);
        when(infoMapper.selectInfoById(5L)).thenReturn(account(5L, "李医生", 2));
        com.ruoyi.system.domain.Department department = new com.ruoyi.system.domain.Department();
        department.setId(20L);
        department.setHospitalId(10L);
        department.setDepartmentName("内科");
        department.setStatus("0");
        when(departmentMapper.selectById(20L)).thenReturn(department);
        com.ruoyi.system.domain.Hospital hospital = new com.ruoyi.system.domain.Hospital();
        hospital.setId(10L);
        hospital.setHospitalName("第一医院");
        hospital.setStatus("0");
        when(hospitalMapper.selectById(10L)).thenReturn(hospital);

        Appointments request = new Appointments();
        request.setPatientId(999L);
        request.setPatientSysUserId(999L);
        request.setPatientName("冒充者");
        request.setDoctorId(5L);
        request.setDoctorSysUserId(5L);
        request.setDepartmentId(20L);

        JSONObject out = svc.createAppointment(request);

        assertEquals(200, out.getIntValue("code"), "实际: " + out);
        verify(appointmentsMapper).insertAppointment(argThat(a ->
                Long.valueOf(3L).equals(a.getPatientSysUserId())
                        && "张三".equals(a.getPatientName())
                        && Long.valueOf(5L).equals(a.getDoctorSysUserId())
                        && Long.valueOf(10L).equals(a.getHospitalId())
                        && Long.valueOf(20L).equals(a.getDepartmentId())
                        && Appointments.STATUS_SCHEDULED.equals(a.getStatus())));
    }

    @Test
    @DisplayName("挂号：live smoke #89 兼容页面传 Info.id(doctorId) 的医生选择并回填 Info.id")
    void patientAppointmentResolvesDoctorInfoId() {
        when(actorResolver.current()).thenReturn(actor(3L, "patient", "张三"));
        com.ruoyi.system.domain.MedicalUserProfile doctorProfile = profile(5L, "doctor", "李医生");
        when(profileMapper.selectByInfoId(5L)).thenReturn(doctorProfile);
        when(infoMapper.selectInfoById(5L)).thenReturn(account(5L, "李医生", 2));
        com.ruoyi.system.domain.Department department = new com.ruoyi.system.domain.Department();
        department.setId(20L);
        department.setHospitalId(10L);
        department.setDepartmentName("内科");
        department.setStatus("0");
        when(departmentMapper.selectById(20L)).thenReturn(department);
        com.ruoyi.system.domain.Hospital hospital = new com.ruoyi.system.domain.Hospital();
        hospital.setId(10L);
        hospital.setHospitalName("第一医院");
        hospital.setStatus("0");
        when(hospitalMapper.selectById(10L)).thenReturn(hospital);

        Appointments request = new Appointments();
        request.setDoctorId(5L); // 页面提交：getAllDoctorsName 的 doctorId 是 Info.id
        request.setDepartmentId(20L);

        JSONObject out = svc.createAppointment(request);

        assertEquals(200, out.getIntValue("code"), "实际: " + out);
        verify(profileMapper).selectByInfoId(5L);
        verify(appointmentsMapper).insertAppointment(argThat(a ->
                Long.valueOf(5L).equals(a.getDoctorSysUserId())
                        && Long.valueOf(5L).equals(a.getDoctorId())
                        && Long.valueOf(3L).equals(a.getPatientId())
                        && Long.valueOf(3L).equals(a.getPatientSysUserId())));
    }

    @Test
    @DisplayName("挂号：医生 ID 指向非医生账号时拒绝")
    void appointmentRejectsNonDoctorTarget() {
        when(actorResolver.current()).thenReturn(actor(3L, "patient", "张三"));
        when(profileMapper.selectBySysUserId(9L)).thenReturn(null);

        Appointments request = new Appointments();
        request.setDoctorId(9L);
        request.setDoctorSysUserId(9L);
        request.setHospitalName("第一医院");
        request.setDepartment("内科");

        JSONObject out = svc.createAppointment(request);

        assertEquals(400, out.getIntValue("code"), "实际: " + out);
        verify(appointmentsMapper, never()).insertAppointment(any());
    }

    @Test
    @DisplayName("病历：必须绑定本人预约，归属取预约快照，初始为 DRAFT 且写 CREATE 版本")
    void createRecordUsesAppointmentOwnership() {
        when(actorResolver.current()).thenReturn(actor(5L, "doctor", "李医生"));
        when(profileMapper.selectBySysUserId(5L)).thenReturn(profile(5L, "doctor", "李医生"));
        Appointments appointment = new Appointments();
        appointment.setId(11L);
        appointment.setPatientId(3L);
        appointment.setPatientSysUserId(3L);
        appointment.setDoctorId(5L);
        appointment.setDoctorSysUserId(5L);
        appointment.setPatientName("张三");
        appointment.setDoctorName("李医生");
        appointment.setHospitalId(10L);
        appointment.setDepartmentId(20L);
        appointment.setHospitalName("第一医院");
        appointment.setDepartment("内科");
        appointment.setStatus(Appointments.STATUS_SCHEDULED);
        when(appointmentsMapper.selectAppointmentById(11L)).thenReturn(appointment);
        when(medicalRecordMapper.selectByAppointmentId(11L)).thenReturn(null);
        org.mockito.Mockito.doAnswer(inv -> {
            MedicalRecord r = inv.getArgument(0);
            r.setId(100L);
            return 1;
        }).when(medicalRecordMapper).insertMedicalRecord(any());

        MedicalRecord request = new MedicalRecord();
        request.setAppointmentId(11L);
        request.setPatientId(999L);
        request.setPatientSysUserId(999L);
        request.setDoctorId(999L);
        request.setDoctorSysUserId(999L);
        request.setCurrentMedicalHistory("主诉头痛");

        JSONObject out = svc.createMedicalRecord(request);

        assertEquals(200, out.getIntValue("code"), "实际: " + out);
        verify(medicalRecordMapper).insertMedicalRecord(argThat(r ->
                Long.valueOf(3L).equals(r.getPatientId())
                        && Long.valueOf(5L).equals(r.getDoctorId())
                        && Long.valueOf(10L).equals(r.getHospitalId())
                        && MedicalRecord.STATUS_DRAFT.equals(r.getStatus())
                        && Integer.valueOf(1).equals(r.getVersionNo())));
        verify(versionMapper).insertVersion(argThat(v ->
                Long.valueOf(100L).equals(v.getRecordId())
                        && Integer.valueOf(1).equals(v.getVersionNo())
                        && "CREATE".equals(v.getChangeType())
                        && v.getSnapshot() != null
                        && v.getSnapshot().contains("主诉头痛")));
    }

    @Test
    @DisplayName("病历：已完成（COMPLETED）不可再编辑，版本不可被覆盖")
    void completedRecordIsImmutable() {
        when(actorResolver.current()).thenReturn(actor(5L, "doctor", "李医生"));
        MedicalRecord existing = new MedicalRecord();
        existing.setId(100L);
        existing.setPatientId(3L);
        existing.setPatientSysUserId(3L);
        existing.setDoctorId(5L);
        existing.setDoctorSysUserId(5L);
        existing.setStatus(MedicalRecord.STATUS_COMPLETED);
        existing.setVersionNo(2);
        when(medicalRecordMapper.selectMedicalRecordById(100L)).thenReturn(existing);

        MedicalRecord patch = new MedicalRecord();
        patch.setId(100L);
        patch.setCurrentMedicalHistory("篡改");

        JSONObject out = svc.updateMedicalRecord(patch);

        assertEquals(403, out.getIntValue("code"), "实际: " + out);
        verify(medicalRecordMapper, never()).updateMedicalRecord(any());
    }

    @Test
    @DisplayName("授权：患者本人可授权医生并设置有效期")
    void patientCanGrantDoctor() {
        when(actorResolver.current()).thenReturn(actor(3L, "patient", "张三"));
        MedicalRecord record = new MedicalRecord();
        record.setId(100L);
        record.setPatientId(3L);
        record.setPatientSysUserId(3L);
        record.setDoctorId(5L);
        record.setDoctorSysUserId(5L);
        when(medicalRecordMapper.selectMedicalRecordById(100L)).thenReturn(record);
        when(profileMapper.selectByInfoId(7L)).thenReturn(doctorProfile(7L, 107L, "王医生"));
        when(authorizationMapper.selectByRecord(100L)).thenReturn(Collections.emptyList());

        JSONObject out = svc.authorizeMedicalRecord(100L, 7L, 24, "会诊");

        assertEquals(200, out.getIntValue("code"), "实际: " + out);
        assertNotNull(out.get("expiresAt"));
        verify(authorizationMapper).insertAuthorization(argThat(a ->
                Long.valueOf(100L).equals(a.getRecordId())
                        && Long.valueOf(3L).equals(a.getPatientId())
                        && Long.valueOf(7L).equals(a.getDoctorId())
                        && Long.valueOf(107L).equals(a.getDoctorSysUserId())
                        && Long.valueOf(3L).equals(a.getPatientSysUserId())
                        && Long.valueOf(3L).equals(a.getGrantedBySysUserId())
                        && "ACTIVE".equals(a.getStatus())
                        && a.getExpiresAt() != null));
        verify(infoMapper, never()).selectInfoById(7L);
    }

    @Test
    @DisplayName("授权：非本人病历不能授权；管理员看不到版本轨迹")
    void nonOwnerCannotGrantAndAdminCannotReadVersions() {
        when(actorResolver.current()).thenReturn(actor(4L, "patient", "李四"));
        MedicalRecord record = new MedicalRecord();
        record.setId(100L);
        record.setPatientId(3L);
        record.setPatientSysUserId(3L);
        record.setDoctorId(5L);
        record.setDoctorSysUserId(5L);
        when(medicalRecordMapper.selectMedicalRecordById(100L)).thenReturn(record);

        JSONObject out = svc.authorizeMedicalRecord(100L, 7L, null, null);
        assertEquals(403, out.getIntValue("code"), "实际: " + out);
        verify(authorizationMapper, never()).insertAuthorization(any());
        // P3：未授权成功的尝试也要有 AUTHORIZATION_CHANGE 失败审计
        verify(auditService).authorizationChange("patient", "李四", "GRANT", "record:100->doctor:7", false);

        when(actorResolver.current()).thenReturn(actor(1L, "admin", "管理员"));
        assertEquals(0, svc.getMedicalRecordVersions(100L).size());
        verify(versionMapper, never()).selectByRecord(any());
    }

    @Test
    @DisplayName("作废（VOID）病历不再对外提供内容：详情 404，列表不返回")
    void voidRecordIsNotServed() {
        when(actorResolver.current()).thenReturn(actor(3L, "patient", "张三"));
        MedicalRecord draft = new MedicalRecord();
        draft.setId(100L);
        draft.setPatientId(3L);
        draft.setPatientSysUserId(3L);
        draft.setDoctorId(5L);
        draft.setDoctorSysUserId(5L);
        draft.setStatus(MedicalRecord.STATUS_DRAFT);
        draft.setVersionNo(1);
        MedicalRecord voided = new MedicalRecord();
        voided.setId(101L);
        voided.setPatientId(3L);
        voided.setPatientSysUserId(3L);
        voided.setDoctorId(5L);
        voided.setDoctorSysUserId(5L);
        voided.setStatus(MedicalRecord.STATUS_VOID);
        voided.setVersionNo(2);
        List<MedicalRecord> rows = Arrays.asList(draft, voided);
        when(medicalRecordMapper.selectByPatientSysUserId(3L)).thenReturn(rows);
        when(medicalRecordMapper.selectMedicalRecordById(101L)).thenReturn(voided);

        assertEquals(1, svc.getMedicalRecordList().size(), "作废病历不应出现在列表里");
        JSONObject detail = svc.getMedicalRecordByIdentityNumber(BigInteger.valueOf(101L));
        assertEquals(404, detail.getIntValue("code"), "实际: " + detail);
    }

    @Test
    @DisplayName("canEdit 只对「主治医生本人 + DRAFT」为 true，被授权医生即使能看也只读")
    void canEditOnlyForOwningDoctorDraft() {
        MedicalRecord record = new MedicalRecord();
        record.setId(100L);
        record.setPatientId(3L);
        record.setPatientSysUserId(3L);
        record.setDoctorId(5L);
        record.setDoctorSysUserId(5L);
        record.setStatus(MedicalRecord.STATUS_DRAFT);
        record.setVersionNo(1);
        when(medicalRecordMapper.selectMedicalRecordById(100L)).thenReturn(record);

        when(actorResolver.current()).thenReturn(actor(5L, "doctor", "李医生"));
        JSONObject ownerView = svc.getMedicalRecordByIdentityNumber(BigInteger.valueOf(100L));
        assertEquals(200, ownerView.getIntValue("code"), "实际: " + ownerView);
        assertTrue(ownerView.getBooleanValue("canEdit"));

        when(actorResolver.current()).thenReturn(actor(8L, "doctor", "王医生"));
        when(authorizationMapper.selectActive(100L, 8L)).thenReturn(new MedicalRecordAuthorization());
        JSONObject authorizedView = svc.getMedicalRecordByIdentityNumber(BigInteger.valueOf(100L));
        assertEquals(200, authorizedView.getIntValue("code"), "实际: " + authorizedView);
        assertEquals(false, authorizedView.getBooleanValue("canEdit"));
    }

    @Test
    @DisplayName("重新授权：覆盖旧有效期并清掉 revoked_at（否则重授权后医生仍看不到）")
    void regrantOverwritesExpiryAndRevocation() {
        when(actorResolver.current()).thenReturn(actor(3L, "patient", "张三"));
        MedicalRecord record = new MedicalRecord();
        record.setId(100L);
        record.setPatientId(3L);
        record.setPatientSysUserId(3L);
        record.setDoctorId(5L);
        record.setDoctorSysUserId(5L);
        when(medicalRecordMapper.selectMedicalRecordById(100L)).thenReturn(record);
        when(profileMapper.selectByInfoId(7L)).thenReturn(doctorProfile(7L, 107L, "王医生"));
        MedicalRecordAuthorization revoked = new MedicalRecordAuthorization();
        revoked.setId(55L);
        revoked.setRecordId(100L);
        revoked.setDoctorId(7L);
        revoked.setDoctorSysUserId(107L);
        revoked.setStatus(MedicalRecordAuthorization.STATUS_REVOKED);
        revoked.setRevokedAt(new java.util.Date());
        revoked.setExpiresAt(new java.util.Date(System.currentTimeMillis() - 3600_000L));
        when(authorizationMapper.selectByRecord(100L)).thenReturn(Collections.singletonList(revoked));

        JSONObject out = svc.authorizeMedicalRecord(100L, 7L, null, "复诊");

        assertEquals(200, out.getIntValue("code"), "实际: " + out);
        verify(authorizationMapper).updateAuthorization(argThat(a ->
                Long.valueOf(55L).equals(a.getId())
                        && a.getExpiresAt() == null
                        && a.getRevokedAt() == null
                        && MedicalRecordAuthorization.STATUS_ACTIVE.equals(a.getStatus())
                        && Long.valueOf(107L).equals(a.getDoctorSysUserId())
                        && Long.valueOf(107L).equals(a.getDoctorSysUserId())
                        && "复诊".equals(a.getReason())));
    }
    private MedicalActor actor(long infoId, String role, String realName) {
        return MedicalActor.of(profile(infoId, role, realName));
    }


    @Test
    @DisplayName("病历：DRAFT 可保存空诊断（v2 新写入字段落库）")
    void createDraftAllowsEmptyDiagnoses() {
        when(actorResolver.current()).thenReturn(actor(5L, "doctor", "李医生"));
        when(profileMapper.selectBySysUserId(5L)).thenReturn(profile(5L, "doctor", "李医生"));
        Appointments appointment = new Appointments();
        appointment.setId(11L);
        appointment.setPatientId(3L);
        appointment.setPatientSysUserId(3L);
        appointment.setDoctorId(5L);
        appointment.setDoctorSysUserId(5L);
        appointment.setPatientName("张三");
        appointment.setDoctorName("李医生");
        appointment.setHospitalId(10L);
        appointment.setDepartmentId(20L);
        appointment.setHospitalName("第一医院");
        appointment.setDepartment("内科");
        appointment.setStatus(Appointments.STATUS_SCHEDULED);
        when(appointmentsMapper.selectAppointmentById(11L)).thenReturn(appointment);
        when(medicalRecordMapper.selectByAppointmentId(11L)).thenReturn(null);
        org.mockito.Mockito.doAnswer(inv -> { MedicalRecord r = inv.getArgument(0); r.setId(100L); return 1; })
                .when(medicalRecordMapper).insertMedicalRecord(any());

        MedicalRecord request = new MedicalRecord();
        request.setAppointmentId(11L);
        request.setCurrentMedicalHistory("主诉头痛");
        request.setDiagnoses(java.util.Collections.emptyList());
        request.setTemplateVersion("  "); // 归一化为 outpatient-v1

        JSONObject out = svc.createMedicalRecord(request);
        assertEquals(200, out.getIntValue("code"), "实际: " + out);
        verify(medicalRecordMapper).insertMedicalRecord(argThat(r ->
                MedicalRecord.TEMPLATE_OUTPATIENT_V1.equals(r.getTemplateVersion())
                        && r.getDiagnoses() != null
                        && r.getDiagnoses().isEmpty()
                        && MedicalRecord.STATUS_DRAFT.equals(r.getStatus())));
    }

    @Test
    @DisplayName("病历：完成前必须至少1条诊断且恰好1条主要诊断")
    void completeRequiresPrimaryDiagnosis() {
        when(actorResolver.current()).thenReturn(actor(5L, "doctor", "李医生"));
        MedicalRecord existing = new MedicalRecord();
        existing.setId(100L);
        existing.setDoctorId(5L);
        existing.setDoctorSysUserId(5L);
        existing.setPatientId(3L);
        existing.setStatus(MedicalRecord.STATUS_DRAFT);
        existing.setVersionNo(1);
        existing.setDiagnoses(java.util.Arrays.asList(dx("感冒", "J06.9", false), dx("咳嗽", "R05", false)));
        when(medicalRecordMapper.selectMedicalRecordById(100L)).thenReturn(existing);

        JSONObject out = svc.completeMedicalRecord(java.math.BigInteger.valueOf(100L));
        assertEquals(400, out.getIntValue("code"), "实际: " + out);
        assertTrue(String.valueOf(out.get("msg")).contains("主要诊断"));
        verify(medicalRecordMapper, never()).updateStatus(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("病历：诊断超过10条拒绝")
    void diagnosisCountLimitEnforced() {
        when(actorResolver.current()).thenReturn(actor(5L, "doctor", "李医生"));
        when(profileMapper.selectBySysUserId(5L)).thenReturn(profile(5L, "doctor", "李医生"));
        Appointments appointment = new Appointments();
        appointment.setId(11L);
        appointment.setPatientId(3L);
        appointment.setPatientSysUserId(3L);
        appointment.setDoctorId(5L);
        appointment.setDoctorSysUserId(5L);
        appointment.setPatientName("张三");
        appointment.setDoctorName("李医生");
        appointment.setStatus(Appointments.STATUS_SCHEDULED);
        when(appointmentsMapper.selectAppointmentById(11L)).thenReturn(appointment);
        when(medicalRecordMapper.selectByAppointmentId(11L)).thenReturn(null);

        java.util.List<com.ruoyi.system.domain.MedicalRecordDiagnosis> list = new java.util.ArrayList<>();
        for (int i = 0; i < 11; i++) {
            list.add(dx("诊断" + i, "C" + i, i == 0));
        }
        MedicalRecord request = new MedicalRecord();
        request.setAppointmentId(11L);
        request.setCurrentMedicalHistory("主诉");
        request.setDiagnoses(list);

        JSONObject out = svc.createMedicalRecord(request);
        assertEquals(400, out.getIntValue("code"), "实际: " + out);
        assertTrue(String.valueOf(out.get("msg")).contains("最多"));
        verify(medicalRecordMapper, never()).insertMedicalRecord(any());
    }
}
