package com.ruoyi.system.service.impl;

import com.alibaba.fastjson2.JSONObject;
import com.ruoyi.common.core.domain.entity.SysDictData;
import com.ruoyi.system.domain.Appointments;
import com.ruoyi.system.domain.MedicalActor;
import com.ruoyi.system.domain.MedicalRecord;
import com.ruoyi.system.domain.MedicalRecordDiagnosis;
import com.ruoyi.system.domain.MedicalRecordVersion;
import com.ruoyi.system.domain.MedicalUserProfile;
import com.ruoyi.system.mapper.AppointmentsMapper;
import com.ruoyi.system.mapper.DepartmentMapper;
import com.ruoyi.system.mapper.HospitalMapper;
import com.ruoyi.system.mapper.MedicalAuditLogMapper;
import com.ruoyi.system.mapper.MedicalRecordAuthorizationMapper;
import com.ruoyi.system.mapper.MedicalRecordMapper;
import com.ruoyi.system.mapper.MedicalRecordVersionMapper;
import com.ruoyi.system.mapper.MedicalUserProfileMapper;
import com.ruoyi.system.mapper.SysDictDataMapper;
import com.ruoyi.system.service.MedicalActorResolver;
import com.ruoyi.system.service.MedicalAuditService;
import com.ruoyi.system.service.MedicalRecordCryptoService;
import com.ruoyi.system.service.MedicalRecordEncryptionMigrator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import java.lang.reflect.Field;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/** 代码评审 S2/S3、P1/P2/P4/P5/P6/P7 的回归测试。 */
@ExtendWith(MockitoExtension.class)
class CodeReviewFixesTest {

    private static final String KEY = "0123456789abcdef0123456789abcdef";

    @Mock private MedicalActorResolver actorResolver;
    @Mock private MedicalAuditService auditService;
    @Mock private MedicalRecordMapper medicalRecordMapper;
    @Mock private MedicalUserProfileMapper profileMapper;
    @Mock private AppointmentsMapper appointmentsMapper;
    @Mock private HospitalMapper hospitalMapper;
    @Mock private DepartmentMapper departmentMapper;
    @Mock private MedicalRecordAuthorizationMapper authorizationMapper;
    @Mock private MedicalRecordVersionMapper versionMapper;
    @Mock private SysDictDataMapper dictDataMapper;
    @Mock private MedicalAuditLogMapper auditLogMapper;

    private BlockServiceImpl svc;

    @BeforeEach
    void setUp() throws Exception {
        svc = new BlockServiceImpl();
        setField(svc, "actorResolver", actorResolver);
        setField(svc, "auditService", auditService);
        setField(svc, "medicalRecordMapper", medicalRecordMapper);
        setField(svc, "profileMapper", profileMapper);
        setField(svc, "appointmentsMapper", appointmentsMapper);
        setField(svc, "hospitalMapper", hospitalMapper);
        setField(svc, "departmentMapper", departmentMapper);
        setField(svc, "authorizationMapper", authorizationMapper);
        setField(svc, "versionMapper", versionMapper);
        setField(svc, "dictDataMapper", dictDataMapper);
        setField(svc, "auditLogMapper", auditLogMapper);
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        Field f = target.getClass().getDeclaredField(name);
        f.setAccessible(true);
        f.set(target, value);
    }

    private MedicalUserProfile profile(long sysUserId, long infoId, String role, String name) {
        MedicalUserProfile p = new MedicalUserProfile();
        p.setSysUserId(sysUserId);
        p.setInfoId(infoId);
        p.setMedicalRole(role);
        p.setRealName(name);
        p.setStatus("0");
        return p;
    }

    private MedicalActor actor(long sysUserId, long infoId, String role, String name) {
        return MedicalActor.of(profile(sysUserId, infoId, role, name));
    }

    private MedicalRecordDiagnosis dx(String name, String code, boolean primary) {
        MedicalRecordDiagnosis d = new MedicalRecordDiagnosis();
        d.setDiagnosisName(name);
        d.setDiagnosisCode(code);
        d.setPrimary(primary);
        return d;
    }

    // ---------------------------------------------------------------- S2

    @Test
    @DisplayName("S2: Spring 绑定的 meditrust.record.key 在无 env/系统属性时也能加解密")
    void springPropertyKeyIsUsedAsFallback() throws Exception {
        String old = System.getProperty(MedicalRecordCryptoService.KEY_PROPERTY);
        System.clearProperty(MedicalRecordCryptoService.KEY_PROPERTY);
        try {
            org.junit.jupiter.api.Assumptions.assumeTrue(System.getenv("MEDITRUST_RECORD_KEY") == null,
                    "环境已注入 MEDITRUST_RECORD_KEY 时该优先级用例不适用");
            MedicalRecordCryptoService crypto = new MedicalRecordCryptoService();
            setField(crypto, "configuredRecordKey", KEY);

            assertEquals(KEY, crypto.resolveKey(null));
            String enc = crypto.encrypt("主诉头痛");
            assertTrue(enc.startsWith(MedicalRecordCryptoService.PREFIX));
            assertEquals("主诉头痛", crypto.decrypt(enc));
            // 显式入参仍然优先
            assertEquals("explicit-key", crypto.resolveKey("explicit-key"));
            // 未配置时仍旧 fail-closed
            MedicalRecordCryptoService empty = new MedicalRecordCryptoService();
            setField(empty, "configuredRecordKey", "");
            assertThrows(IllegalStateException.class, () -> empty.encrypt("x"));
        } finally {
            if (old == null) System.clearProperty(MedicalRecordCryptoService.KEY_PROPERTY);
            else System.setProperty(MedicalRecordCryptoService.KEY_PROPERTY, old);
        }
    }

    // ---------------------------------------------------------------- S3

    @Test
    @DisplayName("S3: 迁移入口经 TransactionTemplate 执行，任一步失败回滚整次迁移")
    void migratorRunRollsBackOnFailure() throws Exception {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        MedicalRecordCryptoService crypto = mock(MedicalRecordCryptoService.class);
        PlatformTransactionManager tx = mock(PlatformTransactionManager.class);
        SimpleTransactionStatus status = new SimpleTransactionStatus();
        when(tx.getTransaction(any())).thenReturn(status);
        when(jdbc.queryForList(anyString())).thenThrow(new RuntimeException("boom"));
        MedicalRecordEncryptionMigrator migrator = new MedicalRecordEncryptionMigrator();
        setField(migrator, "jdbcTemplate", jdbc);
        setField(migrator, "cryptoService", crypto);
        setField(migrator, "transactionManager", tx);

        RuntimeException ex = assertThrows(RuntimeException.class, () -> migrator.run(null));
        assertEquals("boom", ex.getMessage());
        verify(tx).rollback(status);
        verify(tx, never()).commit(any());
    }

    @Test
    @DisplayName("S3: 无待迁移行时经同一事务提交")
    void migratorRunCommitsOnSuccess() throws Exception {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        MedicalRecordCryptoService crypto = mock(MedicalRecordCryptoService.class);
        PlatformTransactionManager tx = mock(PlatformTransactionManager.class);
        SimpleTransactionStatus status = new SimpleTransactionStatus();
        when(tx.getTransaction(any())).thenReturn(status);
        when(jdbc.queryForList(anyString())).thenReturn(Collections.emptyList());
        MedicalRecordEncryptionMigrator migrator = new MedicalRecordEncryptionMigrator();
        setField(migrator, "jdbcTemplate", jdbc);
        setField(migrator, "cryptoService", crypto);
        setField(migrator, "transactionManager", tx);

        migrator.run(null);

        verify(tx).commit(status);
        verify(tx, never()).rollback(any());
    }

    // ---------------------------------------------------------------- P1

    @Test
    @DisplayName("P1: 诊断词典只返回启用项，映射为 diagnosisName/diagnosisCode/sort")
    void diagnosisDictionaryMapsEnabledEntries() {
        SysDictData ok = new SysDictData();
        ok.setDictLabel(" 急性上呼吸道感染 ");
        ok.setDictValue(" J06.9 ");
        ok.setDictSort(1L);
        ok.setStatus("0");
        SysDictData disabled = new SysDictData();
        disabled.setDictLabel("停用诊断");
        disabled.setDictValue("X00");
        disabled.setStatus("1");
        SysDictData blank = new SysDictData();
        blank.setDictLabel("  ");
        blank.setDictValue("X01");
        blank.setStatus("0");
        when(dictDataMapper.selectDictDataByType("med_diagnosis")).thenReturn(Arrays.asList(ok, disabled, blank));

        List<JSONObject> dict = svc.getDiagnosisDictionary();

        assertEquals(1, dict.size());
        assertEquals("急性上呼吸道感染", dict.get(0).getString("diagnosisName"));
        assertEquals("J06.9", dict.get(0).getString("diagnosisCode"));
        assertEquals(1L, ((Number) dict.get(0).get("sort")).longValue());
        verify(dictDataMapper).selectDictDataByType("med_diagnosis");
    }

    // ---------------------------------------------------------------- P4

    @Test
    @DisplayName("P4: 更新预约接口忽略请求体 status，保留库内状态（不能绕过状态审计）")
    void updateAppointmentIgnoresBodyStatus() {
        when(actorResolver.current()).thenReturn(actor(200L, 10L, "doctor", "李医生"));
        Appointments existing = new Appointments();
        existing.setId(9L);
        existing.setStatus(Appointments.STATUS_SCHEDULED);
        existing.setDoctorSysUserId(200L);
        existing.setPatientSysUserId(100L);
        existing.setRemark("旧备注");
        existing.setHospitalId(1L);
        existing.setDepartmentId(2L);
        existing.setHospitalName("第一医院");
        existing.setDepartment("内科");
        when(appointmentsMapper.selectAppointmentById(9L)).thenReturn(existing);

        Appointments body = new Appointments();
        body.setId(9L);
        body.setStatus(Appointments.STATUS_CANCELLED);
        body.setRemark("新备注");

        JSONObject out = svc.updateAppointment(body);

        assertEquals(200, out.getIntValue("code"), "实际: " + out);
        verify(appointmentsMapper).updateAppointment(argThat(a ->
                Long.valueOf(9L).equals(a.getId())
                        && Appointments.STATUS_SCHEDULED.equals(a.getStatus())
                        && "新备注".equals(a.getRemark())));
    }

    // ---------------------------------------------------------------- P2

    @Test
    @DisplayName("P2: 版本轨迹返回每个版本的 templateVersion 快照")
    void versionListReturnsTemplateVersion() {
        when(actorResolver.current()).thenReturn(actor(100L, 100L, "patient", "张三"));
        MedicalRecord record = new MedicalRecord();
        record.setId(100L);
        record.setPatientSysUserId(100L);
        record.setDoctorSysUserId(5L);
        when(medicalRecordMapper.selectMedicalRecordById(100L)).thenReturn(record);
        MedicalRecordVersion v2 = new MedicalRecordVersion();
        v2.setVersionNo(2);
        v2.setChangeType(MedicalRecordVersion.CHANGE_UPDATE);
        v2.setCanonicalVersion(2);
        v2.setTemplateVersion(MedicalRecord.TEMPLATE_OUTPATIENT_V1);
        v2.setCreatedBy(100L);
        v2.setCreatedAt(new Date());
        when(versionMapper.selectByRecord(100L)).thenReturn(Collections.singletonList(v2));

        List<JSONObject> versions = svc.getMedicalRecordVersions(100L);

        assertEquals(1, versions.size());
        assertEquals(MedicalRecord.TEMPLATE_OUTPATIENT_V1, versions.get(0).getString("templateVersion"));
        assertEquals(2, versions.get(0).getIntValue("canonicalVersion"));
    }

    // ---------------------------------------------------------------- P5/P6

    private Appointments doctorAppointment() {
        Appointments appointment = new Appointments();
        appointment.setId(11L);
        appointment.setPatientId(3L);
        appointment.setPatientSysUserId(300L);
        appointment.setDoctorId(5L);
        appointment.setDoctorSysUserId(500L);
        appointment.setPatientName("张三");
        appointment.setDoctorName("李医生");
        appointment.setHospitalId(10L);
        appointment.setDepartmentId(20L);
        appointment.setHospitalName("第一医院");
        appointment.setDepartment("内科");
        appointment.setStatus(Appointments.STATUS_SCHEDULED);
        return appointment;
    }

    @Test
    @DisplayName("P5/P6: 新建草稿忽略客户端 templateVersion，NULL 诊断落库为 [] 且版本快照为 v2/outpatient-v1")
    void createDraftNormalizesTemplateAndDiagnoses() {
        when(actorResolver.current()).thenReturn(actor(500L, 5L, "doctor", "李医生"));
        when(profileMapper.selectBySysUserId(500L)).thenReturn(profile(500L, 5L, "doctor", "李医生"));
        when(appointmentsMapper.selectAppointmentById(11L)).thenReturn(doctorAppointment());
        when(medicalRecordMapper.selectByAppointmentId(11L)).thenReturn(null);
        doAnswer(inv -> { MedicalRecord r = inv.getArgument(0); r.setId(100L); return 1; })
                .when(medicalRecordMapper).insertMedicalRecord(any());

        MedicalRecord request = new MedicalRecord();
        request.setAppointmentId(11L);
        request.setCurrentMedicalHistory("主诉头痛");
        request.setDiagnoses(null);
        request.setTemplateVersion("custom-v9");

        JSONObject out = svc.createMedicalRecord(request);

        assertEquals(200, out.getIntValue("code"), "实际: " + out);
        verify(medicalRecordMapper).insertMedicalRecord(argThat(r ->
                MedicalRecord.TEMPLATE_OUTPATIENT_V1.equals(r.getTemplateVersion())
                        && r.getDiagnoses() != null && r.getDiagnoses().isEmpty()));
        verify(versionMapper).insertVersion(argThat(v ->
                Integer.valueOf(2).equals(v.getCanonicalVersion())
                        && MedicalRecord.TEMPLATE_OUTPATIENT_V1.equals(v.getTemplateVersion())));
    }

    @Test
    @DisplayName("P7: 新建时诊断超过 10 条仍记 RECORD_WRITE CREATE 失败审计")
    void createInvalidDiagnosesAuditsFailure() {
        when(actorResolver.current()).thenReturn(actor(500L, 5L, "doctor", "李医生"));
        when(profileMapper.selectBySysUserId(500L)).thenReturn(profile(500L, 5L, "doctor", "李医生"));
        when(appointmentsMapper.selectAppointmentById(11L)).thenReturn(doctorAppointment());
        when(medicalRecordMapper.selectByAppointmentId(11L)).thenReturn(null);
        List<MedicalRecordDiagnosis> list = new ArrayList<>();
        for (int i = 0; i < 11; i++) list.add(dx("诊断" + i, "C" + i, i == 0));
        MedicalRecord request = new MedicalRecord();
        request.setAppointmentId(11L);
        request.setDiagnoses(list);

        JSONObject out = svc.createMedicalRecord(request);

        assertEquals(400, out.getIntValue("code"), "实际: " + out);
        verify(auditService).recordWrite("doctor", "李医生", "CREATE", "appointment:11", false);
        verify(medicalRecordMapper, never()).insertMedicalRecord(any());
    }

    @Test
    @DisplayName("P5: 旧 v1 草稿（诊断/模板均 NULL）完成失败时不得被改写为 v2，并记失败审计")
    void completeLegacyDraftDoesNotUpgradeOrWrite() {
        when(actorResolver.current()).thenReturn(actor(500L, 5L, "doctor", "李医生"));
        MedicalRecord existing = new MedicalRecord();
        existing.setId(100L);
        existing.setDoctorId(5L);
        existing.setDoctorSysUserId(500L);
        existing.setPatientId(3L);
        existing.setStatus(MedicalRecord.STATUS_DRAFT);
        existing.setVersionNo(1);
        when(medicalRecordMapper.selectMedicalRecordById(100L)).thenReturn(existing);

        JSONObject out = svc.completeMedicalRecord(BigInteger.valueOf(100L));

        assertEquals(400, out.getIntValue("code"), "实际: " + out);
        assertNull(existing.getDiagnoses(), "旧行诊断应保持 NULL");
        assertNull(existing.getTemplateVersion(), "旧行模板版本应保持 NULL");
        verify(medicalRecordMapper, never()).updateMedicalRecord(any());
        verify(medicalRecordMapper, never()).updateStatus(any(), any(), any(), any(), any());
        verify(versionMapper, never()).insertVersion(any());
        verify(auditService).recordWrite("doctor", "李医生", "COMPLETE", "record:100", false);
    }
}
