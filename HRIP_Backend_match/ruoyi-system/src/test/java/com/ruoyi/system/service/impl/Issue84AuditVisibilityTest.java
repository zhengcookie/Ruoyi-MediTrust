package com.ruoyi.system.service.impl;

import com.ruoyi.system.domain.Appointments;
import com.ruoyi.system.domain.MedicalAuditLog;
import com.ruoyi.system.domain.MedicalRecord;
import com.ruoyi.system.domain.MedicalUserProfile;
import com.ruoyi.system.mapper.AppointmentsMapper;
import com.ruoyi.system.mapper.DepartmentMapper;
import com.ruoyi.system.mapper.HospitalMapper;
import com.ruoyi.system.mapper.InfoMapper;
import com.ruoyi.system.mapper.MedicalAuditLogMapper;
import com.ruoyi.system.mapper.MedicalRecordAuthorizationMapper;
import com.ruoyi.system.mapper.MedicalRecordEvidenceMapper;
import com.ruoyi.system.mapper.MedicalRecordMapper;
import com.ruoyi.system.mapper.MedicalRecordVersionMapper;
import com.ruoyi.system.mapper.MedicalUserProfileMapper;
import com.ruoyi.system.mapper.SysUserMapper;
import com.ruoyi.system.service.MedicalAccessPolicy;
import com.ruoyi.system.service.MedicalAuditService;
import com.ruoyi.system.service.MedicalRecordEvidenceService;
import com.ruoyi.system.service.MedicalActorResolver;
import com.ruoyi.system.domain.MedicalActor;
import org.fisco.bcos.sdk.client.Client;
import org.fisco.bcos.sdk.crypto.keypair.CryptoKeyPair;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class Issue84AuditVisibilityTest {

    @Mock private MedicalActorResolver actorResolver;
    @Mock private MedicalAuditService auditService;
    @Mock private MedicalRecordMapper medicalRecordMapper;
    @Mock private MedicalUserProfileMapper profileMapper;
    @Mock private AppointmentsMapper appointmentsMapper;
    @Mock private SysUserMapper sysUserMapper;
    @Mock private InfoMapper infoMapper;
    @Mock private HospitalMapper hospitalMapper;
    @Mock private DepartmentMapper departmentMapper;
    @Mock private MedicalRecordAuthorizationMapper authorizationMapper;
    @Mock private MedicalRecordVersionMapper versionMapper;
    @Mock private MedicalRecordEvidenceService evidenceService;
    @Mock private MedicalRecordEvidenceMapper evidenceMapper;
    @Mock private MedicalAuditLogMapper auditLogMapper;
    @Mock private Client client;
    @Mock private CryptoKeyPair cryptoKeyPair;

    private BlockServiceImpl svc;

    @BeforeEach
    void setUp() throws Exception {
        svc = new BlockServiceImpl();
        set(svc, "actorResolver", actorResolver);
        set(svc, "auditService", auditService);
        set(svc, "medicalRecordMapper", medicalRecordMapper);
        set(svc, "profileMapper", profileMapper);
        set(svc, "appointmentsMapper", appointmentsMapper);
        set(svc, "sysUserMapper", sysUserMapper);
        set(svc, "infoMapper", infoMapper);
        set(svc, "hospitalMapper", hospitalMapper);
        set(svc, "departmentMapper", departmentMapper);
        set(svc, "authorizationMapper", authorizationMapper);
        set(svc, "versionMapper", versionMapper);
        set(svc, "evidenceService", evidenceService);
        set(svc, "evidenceMapper", evidenceMapper);
        set(svc, "auditLogMapper", auditLogMapper);
        set(svc, "client", client);
        set(svc, "cryptoKeyPair", cryptoKeyPair);

    }

    private static void set(Object target, String field, Object value) throws Exception {
        Field f = target.getClass().getDeclaredField(field);
        f.setAccessible(true);
        f.set(target, value);
    }

    private MedicalActor actor(String role, Long sysUserId, String name) {
        MedicalUserProfile p = new MedicalUserProfile();
        p.setSysUserId(sysUserId);
        p.setMedicalRole(role);
        p.setRealName(name);
        p.setStatus("0");
        return MedicalActor.of(p);
    }

    private MedicalAuditLog log(long id, String action, String actor, String role, String resource, String op, String result) {
        MedicalAuditLog l = new MedicalAuditLog();
        l.setId(id);
        l.setAction(action);
        l.setActor(actor);
        l.setRole(role);
        l.setResource(resource);
        l.setOperation(op);
        l.setResult(result);
        l.setCreatedAt(new Date(1000L + id));
        return l;
    }

    @Test
    @DisplayName("issue84: patient sees own authorization/access/record-write/appointment audit only")
    void patientSeesOwnAudit() {
        when(actorResolver.current()).thenReturn(actor(MedicalAccessPolicy.ROLE_PATIENT, 100L, "张三"));
        MedicalRecord rec = new MedicalRecord();
        rec.setId(77L);
        when(medicalRecordMapper.selectByPatientSysUserId(100L)).thenReturn(Collections.singletonList(rec));
        when(appointmentsMapper.selectAppointmentsByPatientSysUserId(100L)).thenReturn(Collections.emptyList());
        when(medicalRecordMapper.selectByDoctorSysUserId(100L)).thenReturn(Collections.emptyList());
        when(appointmentsMapper.selectAppointmentsByDoctorSysUserId(100L)).thenReturn(Collections.emptyList());

        List<MedicalAuditLog> rows = Arrays.asList(
                log(1, MedicalAuditService.ACTION_AUTHORIZATION_CHANGE, "张**", "patient", "record:77->doctor:9", "GRANT", "SUCCESS"),
                log(2, MedicalAuditService.ACTION_SENSITIVE_VIEW, "李**", "doctor", "record:77", null, "SUCCESS"),
                log(3, MedicalAuditService.ACTION_RECORD_WRITE, "李**", "doctor", "record:88", "UPDATE", "SUCCESS"),
                log(4, MedicalAuditService.ACTION_ACCESS_DENIED, "王**", "admin", "appointment:5", null, "FAILURE")
        );
        when(auditLogMapper.selectLogList(isNull(), isNull(), any(), any(), eq(0), eq(500))).thenReturn(rows);

        Map<String, Object> out = svc.getMyAuditLogs(null, null, null, 1, 20);

        assertEquals(200, out.get("code"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items = (List<Map<String, Object>>) out.get("rows");
        assertEquals(2, items.size(), "only own-record related rows should be visible");
        assertEquals(1L, items.get(0).get("id"));
        assertEquals(2L, items.get(1).get("id"));
        // no plaintext fields beyond masked actor/resource
        assertFalse(items.get(0).containsKey("diagnosis"));
    }

    @Test
    @DisplayName("issue84: doctor sees only own-related authorization records")
    void doctorSeesOnlyOwnAuthorizationRecords() {
        when(actorResolver.current()).thenReturn(actor(MedicalAccessPolicy.ROLE_DOCTOR, 200L, "李四"));
        MedicalRecord rec = new MedicalRecord();
        rec.setId(77L);
        when(medicalRecordMapper.selectByPatientSysUserId(200L)).thenReturn(Collections.emptyList());
        when(appointmentsMapper.selectAppointmentsByPatientSysUserId(200L)).thenReturn(Collections.emptyList());
        when(medicalRecordMapper.selectByDoctorSysUserId(200L)).thenReturn(Collections.singletonList(rec));
        when(appointmentsMapper.selectAppointmentsByDoctorSysUserId(200L)).thenReturn(Collections.emptyList());

        List<MedicalAuditLog> rows = Arrays.asList(
                log(1, MedicalAuditService.ACTION_AUTHORIZATION_CHANGE, "张**", "patient", "record:77->doctor:200", "GRANT", "SUCCESS"),
                log(2, MedicalAuditService.ACTION_AUTHORIZATION_CHANGE, "张**", "patient", "record:88->doctor:201", "GRANT", "SUCCESS"),
                log(3, MedicalAuditService.ACTION_RECORD_WRITE, "李**", "doctor", "record:77", "UPDATE", "SUCCESS")
        );
        when(auditLogMapper.selectLogList(isNull(), isNull(), any(), any(), eq(0), eq(500))).thenReturn(rows);

        Map<String, Object> out = svc.getMyAuditLogs(null, null, null, 1, 20);

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items = (List<Map<String, Object>>) out.get("rows");
        assertEquals(1, items.size());
        assertEquals(MedicalAuditService.ACTION_AUTHORIZATION_CHANGE, items.get(0).get("action"));
        assertEquals("record:77->doctor:200", items.get(0).get("resource"));
    }

    @Test
    @DisplayName("issue84: admin getAuditLogs remains admin-only full view")
    void adminAuditStillGuarded() {
        when(actorResolver.current()).thenReturn(actor(MedicalAccessPolicy.ROLE_DOCTOR, 200L, "李四"));
        Map<String, Object> out = svc.getAuditLogs(null, null, null, null, 1, 20);
        assertEquals(403, out.get("code"));
        verify(auditLogMapper, never()).selectLogList(any(), any(), any(), any(), anyInt(), anyInt());
    }
}
