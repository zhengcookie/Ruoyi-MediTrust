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
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * #84 本人审计可见性（代码评审 P8/P9/M2 后：过滤、总数、分页全部下推 SQL）。
 * 这里验证服务交给 Mapper 的口径参数；SQL 文本本身由 AuditVisibilitySqlTest 断言。
 */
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
        ChainGatewayTestSupport.install(svc, client, cryptoKeyPair);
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
    @DisplayName("issue84: patient's mapper call is scoped by own sys_user_id records/appointments, mask and page")
    void patientSeesOwnAudit() {
        when(actorResolver.current()).thenReturn(actor(MedicalAccessPolicy.ROLE_PATIENT, 100L, "张三"));
        MedicalRecord rec = new MedicalRecord();
        rec.setId(77L);
        when(medicalRecordMapper.selectByPatientSysUserId(100L)).thenReturn(Collections.singletonList(rec));
        Appointments appt = new Appointments();
        appt.setId(5L);
        when(appointmentsMapper.selectAppointmentsByPatientSysUserId(100L)).thenReturn(Collections.singletonList(appt));

        // mapper 已按可见性/分页完成过滤：本页只返回两条可见行，总数 2
        List<MedicalAuditLog> pageRows = Arrays.asList(
                log(1, MedicalAuditService.ACTION_AUTHORIZATION_CHANGE, "张*", "patient", "record:77->doctor:9", "GRANT", "SUCCESS"),
                log(2, MedicalAuditService.ACTION_SENSITIVE_VIEW, "李*", "doctor", "record:77", null, "SUCCESS"));
        when(auditLogMapper.countMyAuditLogs(isNull(), isNull(), isNull(), eq("张*"), eq(100L), eq("patient"),
                anyCollection(), anyCollection(), anyCollection())).thenReturn(2);
        when(auditLogMapper.selectMyAuditLogs(isNull(), isNull(), isNull(), eq("张*"), eq(100L), eq("patient"),
                anyCollection(), anyCollection(), anyCollection(), eq(0), eq(20))).thenReturn(pageRows);

        Map<String, Object> out = svc.getMyAuditLogs(null, null, null, 1, 20);

        assertEquals(200, out.get("code"));
        assertEquals(2, out.get("total"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items = (List<Map<String, Object>>) out.get("rows");
        assertEquals(2, items.size());
        assertEquals(1L, items.get(0).get("id"));
        assertEquals(2L, items.get(1).get("id"));
        assertFalse(items.get(0).containsKey("diagnosis"));

        ArgumentCaptor<Collection<String>> allowed = collectionCaptor();
        ArgumentCaptor<Collection<String>> records = collectionCaptor();
        ArgumentCaptor<Collection<String>> appointments = collectionCaptor();
        verify(auditLogMapper).selectMyAuditLogs(isNull(), isNull(), isNull(), eq("张*"), eq(100L), eq("patient"),
                allowed.capture(), records.capture(), appointments.capture(), eq(0), eq(20));
        assertTrue(allowed.getValue().contains(MedicalAuditService.ACTION_SENSITIVE_VIEW));
        assertTrue(allowed.getValue().contains(MedicalAuditService.ACTION_AUTHORIZATION_CHANGE));
        assertTrue(allowed.getValue().contains(MedicalAuditService.ACTION_RECORD_WRITE));
        assertTrue(allowed.getValue().contains(MedicalAuditService.ACTION_APPOINTMENT_STATUS));
        assertTrue(allowed.getValue().contains(MedicalAuditService.ACTION_ACCESS_DENIED));
        assertEquals(Collections.singleton("record:77"), records.getValue());
        assertEquals(Collections.singleton("appointment:5"), appointments.getValue());
        // P9：不再先拉前 500 行在内存里筛
        verify(auditLogMapper, never()).selectLogList(any(), any(), any(), any(), anyInt(), anyInt());
        verify(auditLogMapper, never()).selectLogList(isNull(), isNull(), any(), any(), eq(0), eq(500));
        // 患者角色不再收集“主治医生”资源
        verify(medicalRecordMapper, never()).selectByDoctorSysUserId(anyLong());
    }

    @Test
    @DisplayName("issue84 + #125: doctor sees own/authorized authorization records and own RECORD_WRITE actions are allowed")
    void doctorSeesOnlyOwnAuthorizationRecords() {
        when(actorResolver.current()).thenReturn(actor(MedicalAccessPolicy.ROLE_DOCTOR, 200L, "李四"));
        MedicalRecord rec = new MedicalRecord();
        rec.setId(77L);
        when(medicalRecordMapper.selectByDoctorSysUserId(200L)).thenReturn(Collections.singletonList(rec));
        when(appointmentsMapper.selectAppointmentsByDoctorSysUserId(200L)).thenReturn(Collections.emptyList());
        when(authorizationMapper.selectRecordIdsByDoctorSysUserId(200L)).thenReturn(Collections.singletonList(77L));

        List<MedicalAuditLog> pageRows = Collections.singletonList(
                log(1, MedicalAuditService.ACTION_AUTHORIZATION_CHANGE, "张*", "patient", "record:77->doctor:200", "GRANT", "SUCCESS"));
        when(auditLogMapper.countMyAuditLogs(isNull(), isNull(), isNull(), eq("李*"), eq(200L), eq("doctor"),
                anyCollection(), anyCollection(), anyCollection())).thenReturn(1);
        when(auditLogMapper.selectMyAuditLogs(isNull(), isNull(), isNull(), eq("李*"), eq(200L), eq("doctor"),
                anyCollection(), anyCollection(), anyCollection(), eq(0), eq(20))).thenReturn(pageRows);

        Map<String, Object> out = svc.getMyAuditLogs(null, null, null, 1, 20);

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items = (List<Map<String, Object>>) out.get("rows");
        assertEquals(1, items.size());
        assertEquals(MedicalAuditService.ACTION_AUTHORIZATION_CHANGE, items.get(0).get("action"));
        assertEquals("record:77->doctor:200", items.get(0).get("resource"));

        ArgumentCaptor<Collection<String>> allowed = collectionCaptor();
        ArgumentCaptor<Collection<String>> records = collectionCaptor();
        verify(auditLogMapper).selectMyAuditLogs(isNull(), isNull(), isNull(), eq("李*"), eq(200L), eq("doctor"),
                allowed.capture(), records.capture(), anyCollection(), eq(0), eq(20));
        // #125：授权变更保留；医生自己的 RECORD_WRITE 也放行到 SQL，再由 SQL 限定 actor=本人 且 operation=SIGN/EVIDENCE。
        assertEquals(java.util.Arrays.asList(MedicalAuditService.ACTION_AUTHORIZATION_CHANGE,
                MedicalAuditService.ACTION_RECORD_WRITE), allowed.getValue());
        assertTrue(records.getValue().contains("record:77"));
    }

    @Test
    @DisplayName("P8: doctor still sees authorization audit of a record whose grant was revoked/expired")
    void doctorSeesHistoricalAuthorizedRecordAudit() {
        when(actorResolver.current()).thenReturn(actor(MedicalAccessPolicy.ROLE_DOCTOR, 200L, "李四"));
        when(medicalRecordMapper.selectByDoctorSysUserId(200L)).thenReturn(Collections.emptyList());
        when(appointmentsMapper.selectAppointmentsByDoctorSysUserId(200L)).thenReturn(Collections.emptyList());
        // 99 是被撤销/过期的历史授权病历：不来自主治列表，只能来自授权关系按 sys_user_id 查询
        when(authorizationMapper.selectRecordIdsByDoctorSysUserId(200L)).thenReturn(Collections.singletonList(99L));
        List<MedicalAuditLog> pageRows = Collections.singletonList(
                log(7, MedicalAuditService.ACTION_AUTHORIZATION_CHANGE, "张*", "patient", "record:99->doctor:200", "REVOKE", "SUCCESS"));
        when(auditLogMapper.countMyAuditLogs(isNull(), isNull(), isNull(), eq("李*"), eq(200L), eq("doctor"),
                anyCollection(), anyCollection(), anyCollection())).thenReturn(1);
        when(auditLogMapper.selectMyAuditLogs(isNull(), isNull(), isNull(), eq("李*"), eq(200L), eq("doctor"),
                anyCollection(), anyCollection(), anyCollection(), eq(0), eq(20))).thenReturn(pageRows);

        Map<String, Object> out = svc.getMyAuditLogs(null, null, null, 1, 20);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items = (List<Map<String, Object>>) out.get("rows");
        assertEquals(1, items.size());
        assertEquals(7L, items.get(0).get("id"));

        ArgumentCaptor<Collection<String>> records = collectionCaptor();
        verify(auditLogMapper).selectMyAuditLogs(isNull(), isNull(), isNull(), eq("李*"), eq(200L), eq("doctor"),
                anyCollection(), records.capture(), anyCollection(), eq(0), eq(20));
        assertTrue(records.getValue().contains("record:99"), "revoked/expired authorized record must stay in scope");
    }

    @Test
    @DisplayName("P9: page 3 is SQL-limited with the real total from count (rows beyond the old 500 window are reachable)")
    void paginationIsPushedDownAndNotCappedAt500() {
        when(actorResolver.current()).thenReturn(actor(MedicalAccessPolicy.ROLE_PATIENT, 100L, "张三"));
        when(medicalRecordMapper.selectByPatientSysUserId(100L)).thenReturn(Collections.emptyList());
        when(appointmentsMapper.selectAppointmentsByPatientSysUserId(100L)).thenReturn(Collections.emptyList());
        when(auditLogMapper.countMyAuditLogs(isNull(), isNull(), isNull(), eq("张*"), eq(100L), eq("patient"),
                anyCollection(), anyCollection(), anyCollection())).thenReturn(537);
        MedicalAuditLog row = log(501, MedicalAuditService.ACTION_ACCESS_DENIED, "张*", "patient", "record:77", null, "FAILURE");
        when(auditLogMapper.selectMyAuditLogs(isNull(), isNull(), isNull(), eq("张*"), eq(100L), eq("patient"),
                anyCollection(), anyCollection(), anyCollection(), eq(40), eq(20))).thenReturn(Collections.singletonList(row));

        Map<String, Object> out = svc.getMyAuditLogs(null, null, null, 3, 20);

        assertEquals(537, out.get("total"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items = (List<Map<String, Object>>) out.get("rows");
        assertEquals(1, items.size());
        assertEquals(501L, items.get(0).get("id"));
        verify(auditLogMapper).selectMyAuditLogs(isNull(), isNull(), isNull(), eq("张*"), eq(100L), eq("patient"),
                anyCollection(), anyCollection(), anyCollection(), eq(40), eq(20));
        verify(auditLogMapper, never()).selectLogList(any(), any(), any(), any(), anyInt(), anyInt());
    }

    @Test
    @DisplayName("P9: empty page still reports the SQL count total without querying rows")
    void emptyPageKeepsTotal() {
        when(actorResolver.current()).thenReturn(actor(MedicalAccessPolicy.ROLE_PATIENT, 100L, "张三"));
        when(medicalRecordMapper.selectByPatientSysUserId(100L)).thenReturn(Collections.emptyList());
        when(appointmentsMapper.selectAppointmentsByPatientSysUserId(100L)).thenReturn(Collections.emptyList());
        when(auditLogMapper.countMyAuditLogs(isNull(), isNull(), isNull(), eq("张*"), eq(100L), eq("patient"),
                anyCollection(), anyCollection(), anyCollection())).thenReturn(0);

        Map<String, Object> out = svc.getMyAuditLogs(null, null, null, 9, 20);

        assertEquals(0, out.get("total"));
        assertTrue(((List<?>) out.get("rows")).isEmpty());
        verify(auditLogMapper, never()).selectMyAuditLogs(any(), any(), any(), any(), any(), any(), any(), any(), any(), anyInt(), anyInt());
    }

    @Test
    @DisplayName("M2: missing sys_user_id yields empty resource sets (no legacy info_id queries)")
    void noSysUserIdMeansNoResourceQueries() {
        when(actorResolver.current()).thenReturn(actor(MedicalAccessPolicy.ROLE_PATIENT, null, "张三"));
        when(auditLogMapper.countMyAuditLogs(isNull(), isNull(), isNull(), eq("张*"), isNull(), eq("patient"),
                anyCollection(), anyCollection(), anyCollection())).thenReturn(0);

        Map<String, Object> out = svc.getMyAuditLogs(null, null, null, 1, 20);

        assertEquals(200, out.get("code"));
        assertEquals(0, out.get("total"));
        verify(medicalRecordMapper, never()).selectByPatientSysUserId(anyLong());
        verify(appointmentsMapper, never()).selectAppointmentsByPatientSysUserId(anyLong());
    }

    @Test
    @DisplayName("issue84: admin getAuditLogs remains admin-only full view")
    void adminAuditStillGuarded() {
        when(actorResolver.current()).thenReturn(actor(MedicalAccessPolicy.ROLE_DOCTOR, 200L, "李四"));
        Map<String, Object> out = svc.getAuditLogs(null, null, null, null, 1, 20);
        assertEquals(403, out.get("code"));
        verify(auditLogMapper, never()).selectLogList(any(), any(), any(), any(), anyInt(), anyInt());
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static ArgumentCaptor<Collection<String>> collectionCaptor() {
        return (ArgumentCaptor) ArgumentCaptor.forClass(Collection.class);
    }
}
