package com.ruoyi.system.service.impl;

import com.ruoyi.system.domain.MedicalActor;
import com.alibaba.fastjson2.JSONObject;
import com.ruoyi.system.domain.MedicalRecord;
import com.ruoyi.system.domain.MedicalRecordEvidence;
import com.ruoyi.system.domain.MedicalUserProfile;
import com.ruoyi.system.mapper.AppointmentsMapper;
import com.ruoyi.system.mapper.DepartmentMapper;
import com.ruoyi.system.mapper.HospitalMapper;
import com.ruoyi.system.mapper.InfoMapper;
import com.ruoyi.system.mapper.MedicalRecordAuthorizationMapper;
import com.ruoyi.system.mapper.MedicalRecordEvidenceMapper;
import com.ruoyi.system.mapper.MedicalRecordMapper;
import com.ruoyi.system.mapper.MedicalRecordVersionMapper;
import com.ruoyi.system.mapper.MedicalUserProfileMapper;
import com.ruoyi.system.mapper.SysUserMapper;
import com.ruoyi.system.service.MedicalAuditService;
import com.ruoyi.system.service.blockchain.EvidenceReceiptProjection;
import com.ruoyi.system.service.blockchain.OnlineDemoAccessGate;
import com.ruoyi.system.service.MedicalRecordEvidenceService;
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
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * T7 管理员病历元数据视图（#21）。
 *
 * <p>两条判据在这里落到服务层：<br>
 * 1) 元数据接口只出元数据，响应体不含 registrationInfo / pastMedicalHistory /
 * currentMedicalHistory / patientName；<br>
 * 2) 管理员调用 {@code /getMedicalRecordByIdentityNumber} 仍然 403 —— 破窗保持关闭。<br>
 * 控制器的 {@code @PreAuthorize("@ss.hasRole('admin')")} 在本仓库测不到（无 MockMvc /
 * spring-security-test / @SpringBootTest），只能靠代码评审保证；这里测的是同一规则的
 * 服务层镜像 {@code requireAdmin} 与独立投影本身。
 */
@ExtendWith(MockitoExtension.class)
class T7RecordMetadataTest {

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
    @Mock private MedicalRecordEvidenceService evidenceService;
    @Mock private MedicalRecordEvidenceMapper evidenceMapper;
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
        set("evidenceService", evidenceService);
        set("evidenceMapper", evidenceMapper);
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

    private MedicalUserProfile profile(String role) {
        MedicalUserProfile p = new MedicalUserProfile();
        p.setSysUserId(3L);
        p.setInfoId(3L);
        p.setMedicalRole(role);
        p.setRealName("王管理");
        p.setStatus("0");
        return p;
    }

    private MedicalRecord record(long id, String status, int versionNo) {
        MedicalRecord r = new MedicalRecord();
        r.setId(id);
        r.setPatientId(101L);
        r.setPatientSysUserId(101L);
        r.setDoctorId(202L);
        r.setDoctorSysUserId(202L);
        r.setHospitalId(1L);
        r.setDepartmentId(2L);
        r.setAppointmentId(303L);
        r.setPatientName("张三");
        r.setDoctorName("李医生");
        r.setHospitalName("第一医院");
        r.setDepartment("内科");
        // 故意填上正文，验证投影不会把它带出去
        r.setRegistrationInfo("主诉：头痛三天");
        r.setPastMedicalHistory("高血压");
        r.setCurrentMedicalHistory("建议休息");
        r.setStatus(status);
        r.setVersionNo(versionNo);
        r.setContentHash("hash-" + id);
        r.setCreatedAt(Timestamp.valueOf("2026-01-02 03:04:05"));
        r.setUpdatedAt(Timestamp.valueOf("2026-01-03 04:05:06"));
        return r;
    }

    @Test
    @DisplayName("T7: 管理员元数据列表只含元数据，不含病历正文与患者姓名")
    void metadataContainsNoContentOrPatientName() {
        when(actorResolver.current()).thenReturn(actor("admin"));
        when(medicalRecordMapper.selectMetadataForAdmin())
                .thenReturn(Arrays.asList(record(1L, MedicalRecord.STATUS_EVIDENCED, 2)));

        MedicalRecordEvidence ev = new MedicalRecordEvidence();
        ev.setRecordId(1L);
        ev.setVersionNo(2);
        ev.setStatus(MedicalRecordEvidence.STATUS_EVIDENCED);
        ev.setTxHash("0xabc");
        ev.setContractAddress("0xdef");
        ev.setBlockNumber("16");
        ev.setEvidenceTime(1767225600L);
        when(evidenceMapper.selectByRecordAndVersion(1L, 2)).thenReturn(ev);

        List<JSONObject> rows = svc.getMedicalRecordMetadataForAdmin();

        assertEquals(1, rows.size());
        JSONObject row = rows.get(0);
        // 允许的元数据字段
        assertEquals(1L, row.getLongValue("recordId"));
        assertEquals(101L, row.getLongValue("patientId"));
        assertEquals(202L, row.getLongValue("doctorId"));
        assertEquals("EVIDENCED", row.getString("status"));
        assertEquals(2, row.getIntValue("versionNo"));
        assertEquals("hash-1", row.getString("contentHash"));
        assertEquals("EVIDENCED", row.getString("evidenceStatus"));
        assertEquals("0xabc", row.getString("txHash"));
        // 判据：正文字段与患者姓名一个字都不能出现
        assertFalse(row.containsKey("registrationInfo"), "不应含主诉: " + row);
        assertFalse(row.containsKey("pastMedicalHistory"), "不应含既往史: " + row);
        assertFalse(row.containsKey("currentMedicalHistory"), "不应含现病史: " + row);
        assertFalse(row.containsKey("patientName"), "不应含患者姓名: " + row);
        assertTrue(row.containsKey("createTime"));
        // 查看元数据也留痕
        verify(auditService).sensitiveView("admin", "王管理", "medical-record-metadata");
    }

    @Test
    @DisplayName("T7: 非管理员读元数据被拒（空列表 + 审计）")
    void nonAdminGetsNoMetadata() {
        when(actorResolver.current()).thenReturn(actor("doctor"));

        List<JSONObject> rows = svc.getMedicalRecordMetadataForAdmin();

        assertTrue(rows.isEmpty());
        verify(medicalRecordMapper, never()).selectMetadataForAdmin();
        verify(auditService).accessDenied("doctor", "王管理", "病历元数据视图");
    }

    @Test
    @DisplayName("T7: 没有病历时返回空列表而不是报错")
    void emptyWhenNoRecords() {
        when(actorResolver.current()).thenReturn(actor("admin"));
        when(medicalRecordMapper.selectMetadataForAdmin()).thenReturn(Collections.emptyList());

        List<JSONObject> rows = svc.getMedicalRecordMetadataForAdmin();

        assertTrue(rows.isEmpty());
        verify(auditService).sensitiveView("admin", "王管理", "medical-record-metadata");
    }

    @Test
    @DisplayName("T7: 证据表异常不阻断元数据列表")
    void evidenceFailureDoesNotBreakMetadata() {
        when(actorResolver.current()).thenReturn(actor("admin"));
        when(medicalRecordMapper.selectMetadataForAdmin())
                .thenReturn(Collections.singletonList(record(9L, MedicalRecord.STATUS_COMPLETED, 1)));
        when(evidenceMapper.selectByRecordAndVersion(9L, 1))
                .thenThrow(new RuntimeException("evidence table down"));

        List<JSONObject> rows = svc.getMedicalRecordMetadataForAdmin();

        assertEquals(1, rows.size());
        assertFalse(rows.get(0).containsKey("evidenceStatus"));
    }

    @Test
    @DisplayName("T7: 管理员调用病历详情接口仍然 403（破窗保持关闭）")
    void adminStillForbiddenFromRecordContent() {
        MedicalRecord existing = record(5L, MedicalRecord.STATUS_EVIDENCED, 1);
        when(medicalRecordMapper.selectMedicalRecordById(5L)).thenReturn(existing);
        when(actorResolver.current()).thenReturn(actor("admin"));
        when(authorizationMapper.selectActive(5L, 3L)).thenReturn(null);

        JSONObject out = svc.getMedicalRecordByIdentityNumber(BigInteger.valueOf(5L));

        assertNotNull(out);
        assertEquals(403, out.getIntValue("code"), "实际: " + out);
        assertFalse(out.containsKey("registrationInfo"));
        assertFalse(out.containsKey("pastMedicalHistory"));
        assertFalse(out.containsKey("currentMedicalHistory"));
        verify(auditService).accessDenied("admin", "王管理", "record:5");
    }
    private MedicalActor actor(String role) {
        return MedicalActor.of(profile(role));
    }

}
