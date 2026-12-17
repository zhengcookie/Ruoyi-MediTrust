package com.ruoyi.system.service.impl;

import com.alibaba.fastjson2.JSONObject;
import com.ruoyi.system.domain.Appointments;
import com.ruoyi.system.domain.MedicalRecord;
import com.ruoyi.system.domain.MedicalActor;
import com.ruoyi.system.mapper.AppointmentsMapper;
import com.ruoyi.system.mapper.MedicalRecordMapper;
import com.ruoyi.system.service.MedicalActorResolver;
import com.ruoyi.system.service.MedicalAuditService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;

import java.lang.reflect.Field;
import java.math.BigInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * issue #87：预约/病历状态本地化 + 软取消 + 本地完成状态事实来源；不依赖旧 MedicalPlatform。
 */
@ExtendWith(MockitoExtension.class)
class Issue87LocalStateTest {

    @Mock private AppointmentsMapper appointmentsMapper;
    @Mock private MedicalRecordMapper medicalRecordMapper;
    @Mock private MedicalActorResolver actorResolver;
    @Mock private MedicalAuditService auditService;

    private BlockServiceImpl svc;

    @BeforeEach
    void setUp() throws Exception {
        svc = new BlockServiceImpl();
        set(svc, "appointmentsMapper", appointmentsMapper);
        set(svc, "medicalRecordMapper", medicalRecordMapper);
        set(svc, "actorResolver", actorResolver);
        set(svc, "auditService", auditService);
        set(svc, "infoMapper", Mockito.mock(com.ruoyi.system.mapper.InfoMapper.class));
        set(svc, "profileMapper", Mockito.mock(com.ruoyi.system.mapper.MedicalUserProfileMapper.class));
        set(svc, "identityService", Mockito.mock(com.ruoyi.system.service.IMedicalIdentityService.class));
        set(svc, "verificationCodeService", Mockito.mock(com.ruoyi.system.service.VerificationCodeService.class));
        set(svc, "sysUserMapper", Mockito.mock(com.ruoyi.system.mapper.SysUserMapper.class));
        set(svc, "hospitalMapper", Mockito.mock(com.ruoyi.system.mapper.HospitalMapper.class));
        set(svc, "departmentMapper", Mockito.mock(com.ruoyi.system.mapper.DepartmentMapper.class));
        set(svc, "authorizationMapper", Mockito.mock(com.ruoyi.system.mapper.MedicalRecordAuthorizationMapper.class));
        set(svc, "versionMapper", Mockito.mock(com.ruoyi.system.mapper.MedicalRecordVersionMapper.class));
    }

    private static void set(Object t, String f, Object v) throws Exception {
        Field x = t.getClass().getDeclaredField(f);
        x.setAccessible(true);
        x.set(t, v);
    }

    private static MedicalActor doctor(long id) {
        MedicalActor a = new MedicalActor();
        a.setSysUserId(id);
        a.setMedicalRole("doctor");
        a.setRealName("doc");
        a.setRoleKeys(java.util.Collections.singletonList("doctor"));
        return a;
    }

    @Test
    @DisplayName("completeAppointment 仅更新本地状态并写审计")
    void completeAppointmentUpdatesLocalOnly() {
        when(actorResolver.current()).thenReturn(doctor(5L));
        Appointments appt = new Appointments();
        appt.setId(11L);
        appt.setDoctorSysUserId(5L);
        appt.setPatientSysUserId(3L);
        appt.setStatus(Appointments.STATUS_SCHEDULED);
        when(appointmentsMapper.selectAppointmentById(11L)).thenReturn(appt);

        JSONObject out = svc.completeAppointment(BigInteger.valueOf(11));

        assertEquals(200, out.getIntValue("code"), "本地完成应成功: " + out);
        verify(appointmentsMapper).updateStatus(eq(11L), eq(Appointments.STATUS_COMPLETED), eq("doc"));
        verify(auditService).appointmentStatus(eq("doctor"), eq("doc"), eq("COMPLETE"), eq("appointment:11"), eq(true));
        verify(appointmentsMapper, never()).deleteAppointmentById(any());
    }

    @Test
    @DisplayName("deleteAppointment 软取消：保留行，仅更新状态并写审计")
    void deleteAppointmentSoftCancels() {
        when(actorResolver.current()).thenReturn(doctor(5L));
        Appointments appt = new Appointments();
        appt.setId(12L);
        appt.setDoctorSysUserId(5L);
        appt.setPatientSysUserId(3L);
        appt.setStatus(Appointments.STATUS_SCHEDULED);
        when(appointmentsMapper.selectAppointmentById(12L)).thenReturn(appt);

        JSONObject out = svc.deleteAppointment(BigInteger.valueOf(12));

        assertEquals(200, out.getIntValue("code"), "软取消应成功: " + out);
        verify(appointmentsMapper).updateStatus(eq(12L), eq(Appointments.STATUS_CANCELLED), eq("doc"));
        verify(appointmentsMapper, never()).deleteAppointmentById(any());
        verify(auditService).appointmentStatus(eq("doctor"), eq("doc"), eq("CANCEL"), eq("appointment:12"), eq(true));
    }

    @Test
    @DisplayName("isCompletedAppointment 以本地状态为唯一事实来源")
    void isCompletedAppointmentReadsLocalOnly() {
        when(actorResolver.current()).thenReturn(doctor(5L));
        Appointments appt = new Appointments();
        appt.setId(13L);
        appt.setDoctorSysUserId(5L);
        appt.setPatientSysUserId(3L);
        appt.setStatus(Appointments.STATUS_CANCELLED);
        when(appointmentsMapper.selectAppointmentById(13L)).thenReturn(appt);

        JSONObject out = svc.isCompletedAppointment(BigInteger.valueOf(13));

        assertEquals(200, out.getIntValue("code"));
        assertEquals(false, out.getBoolean("data"), "CANCELLED 不应被视为 completed");
    }

    @Test
    @DisplayName("isCompleteMedicalRecord 以本地状态为唯一事实来源")
    void isCompleteMedicalRecordReadsLocalOnly() {
        when(actorResolver.current()).thenReturn(doctor(5L));
        MedicalRecord rec = new MedicalRecord();
        rec.setId(21L);
        rec.setDoctorSysUserId(5L);
        rec.setPatientSysUserId(3L);
        rec.setStatus(MedicalRecord.STATUS_DRAFT);
        when(medicalRecordMapper.selectMedicalRecordById(21L)).thenReturn(rec);

        JSONObject out = svc.isCompleteMedicalRecord(BigInteger.valueOf(21));

        assertEquals(200, out.getIntValue("code"));
        assertEquals(false, out.getBoolean("data"));
    }
}
