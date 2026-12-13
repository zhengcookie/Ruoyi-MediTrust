package com.ruoyi.system.service.impl;

import com.ruoyi.system.domain.MedicalActor;
import com.ruoyi.system.domain.MedicalAuditLog;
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
import com.ruoyi.system.service.MedicalAuditService;
import com.ruoyi.system.service.MedicalRecordEvidenceService;
import com.ruoyi.system.service.MedicalActorResolver;
import com.ruoyi.system.service.VerificationCodeService;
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
import java.sql.Timestamp;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * T8 审计日志可查询（#23）。
 *
 * <p>覆盖四件事：<br>
 * 1) 落库的记录已脱敏，且不携带病历正文 / 明文密码 / 验证码；<br>
 * 2) 查询接口按动作 / 操作者 / 时间范围过滤，并正确换算 offset/limit；<br>
 * 3) 非管理员被拒（服务层镜像 {@code requireAdmin}，控制器的 @PreAuthorize 在本仓库测不到）；<br>
 * 4) 审计落库失败不反向打断业务。
 */
@ExtendWith(MockitoExtension.class)
class T8AuditLogTest {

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
    @Mock private MedicalAuditLogMapper auditLogMapper;
    @Mock private Client client;
    @Mock private CryptoKeyPair cryptoKeyPair;

    private BlockServiceImpl svc;

    @BeforeEach
    void setUp() throws Exception {
        svc = new BlockServiceImpl();
        set(svc, "infoMapper", infoMapper);
        set(svc, "appointmentsMapper", appointmentsMapper);
        set(svc, "medicalRecordMapper", medicalRecordMapper);
        set(svc, "profileMapper", profileMapper);
        set(svc, "sysUserMapper", sysUserMapper);
        set(svc, "actorResolver", actorResolver);
        set(svc, "verificationCodeService", verificationCodeService);
        set(svc, "auditService", auditService);
        set(svc, "hospitalMapper", hospitalMapper);
        set(svc, "departmentMapper", departmentMapper);
        set(svc, "authorizationMapper", authorizationMapper);
        set(svc, "versionMapper", versionMapper);
        set(svc, "evidenceService", evidenceService);
        set(svc, "evidenceMapper", evidenceMapper);
        set(svc, "auditLogMapper", auditLogMapper);
        set(svc, "client", client);
        set(svc, "cryptoKeyPair", cryptoKeyPair);
        set(svc, "contractAddress", "0x0");
    }

    private void set(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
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

    private MedicalAuditLog row(long id, String action, String actor) {
        MedicalAuditLog log = new MedicalAuditLog();
        log.setId(id);
        log.setAction(action);
        log.setActor(actor);
        log.setRole("admin");
        log.setResource("hospital:3");
        log.setOperation("UPDATE_HOSPITAL");
        log.setResult("SUCCESS");
        log.setCreatedAt(Timestamp.valueOf("2026-02-03 04:05:06"));
        return log;
    }

    // ------------------------------------------------------------------
    // 查询
    // ------------------------------------------------------------------

    @Test
    @DisplayName("T8: 管理员按动作/操作者/时间过滤并分页，offset 按页号换算")
    void adminFiltersAndPaginates() {
        when(actorResolver.current()).thenReturn(actor("admin"));
        when(auditLogMapper.countLogs(eq("SENSITIVE_VIEW"), eq("王"), any(Date.class), any(Date.class)))
                .thenReturn(42);
        when(auditLogMapper.selectLogList(eq("SENSITIVE_VIEW"), eq("王"), any(Date.class), any(Date.class),
                eq(20), eq(20)))
                .thenReturn(Collections.singletonList(row(9L, "SENSITIVE_VIEW", "王*")));

        Map<String, Object> out = svc.getAuditLogs("SENSITIVE_VIEW", "王", 1000L, 2000L, 2, 20);

        assertEquals(200, out.get("code"));
        assertEquals(42, out.get("total"));
        assertEquals(2, out.get("pageNum"));
        assertEquals(20, out.get("pageSize"));
        List<?> rows = (List<?>) out.get("rows");
        assertEquals(1, rows.size());
        verify(auditLogMapper).selectLogList(
                eq("SENSITIVE_VIEW"), eq("王"), eq(new Date(1000L)), eq(new Date(2000L)), eq(20), eq(20));
    }

    @Test
    @DisplayName("T8: pageSize 超过 200 时被钳制，pageNum 小于 1 时归 1")
    void pageSizeClampedAndPageFloor() {
        when(actorResolver.current()).thenReturn(actor("admin"));
        when(auditLogMapper.countLogs(isNull(), isNull(), isNull(), isNull())).thenReturn(0);
        when(auditLogMapper.selectLogList(isNull(), isNull(), isNull(), isNull(), eq(0), eq(200)))
                .thenReturn(Collections.emptyList());

        Map<String, Object> out = svc.getAuditLogs(null, null, null, null, 0, 1000);

        assertEquals(1, out.get("pageNum"));
        assertEquals(200, out.get("pageSize"));
    }

    @Test
    @DisplayName("T8: 非管理员查询被拒（403，且不触达数据层）")
    void nonAdminCannotQuery() {
        when(actorResolver.current()).thenReturn(actor("doctor"));

        Map<String, Object> out = svc.getAuditLogs(null, null, null, null, 1, 20);

        assertEquals(403, out.get("code"));
        assertEquals(0, out.get("total"));
        assertTrue(((List<?>) out.get("rows")).isEmpty());
        verify(auditLogMapper, never()).countLogs(anyString(), anyString(), any(), any());
        verify(auditLogMapper, never()).selectLogList(anyString(), anyString(), any(), any(),
                org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.anyInt());
        verify(auditService).accessDenied("doctor", "王管理", "审计日志查询");
    }

    // ------------------------------------------------------------------
    // 落库内容
    // ------------------------------------------------------------------

    @Test
    @DisplayName("T8: 敏感查看落库时操作者脱敏，资源只含业务 ID，不带病历正文")
    void sensitiveViewPersistsMaskedActorOnly() throws Exception {
        MedicalAuditService service = new MedicalAuditService();
        set(service, "auditLogMapper", auditLogMapper);

        service.sensitiveView("doctor", "李医生", "record:12");

        ArgumentCaptor<MedicalAuditLog> captor = ArgumentCaptor.forClass(MedicalAuditLog.class);
        verify(auditLogMapper).insertLog(captor.capture());
        MedicalAuditLog log = captor.getValue();
        assertEquals("SENSITIVE_VIEW", log.getAction());
        assertEquals("李**", log.getActor(), "姓名必须脱敏");
        assertEquals("doctor", log.getRole());
        assertEquals("record:12", log.getResource());
        assertEquals("SUCCESS", log.getResult());
        // 整个对象里不能出现正文/口令/验证码类型的字段或值
        String flat = String.valueOf(log);
        assertFalse(flat.contains("主诉"), "审计对象不应含病历正文: " + flat);
        assertFalse(flat.toLowerCase().contains("password"), "审计对象不应含密码字段: " + flat);
        assertFalse(flat.contains("验证码"), "审计对象不应含验证码: " + flat);
    }

    @Test
    @DisplayName("T8: 拒访落库为 FAILURE 且保留资源指针")
    void accessDeniedPersistedAsFailure() throws Exception {
        MedicalAuditService service = new MedicalAuditService();
        set(service, "auditLogMapper", auditLogMapper);

        service.accessDenied("admin", "王管理", "record:5");

        ArgumentCaptor<MedicalAuditLog> captor = ArgumentCaptor.forClass(MedicalAuditLog.class);
        verify(auditLogMapper).insertLog(captor.capture());
        assertEquals("ACCESS_DENIED", captor.getValue().getAction());
        assertEquals("王**", captor.getValue().getActor());
        assertEquals("FAILURE", captor.getValue().getResult());
    }

    @Test
    @DisplayName("T8: 审计落库异常不打断业务")
    void auditFailureDoesNotBreakBusiness() throws Exception {
        MedicalAuditService service = new MedicalAuditService();
        set(service, "auditLogMapper", auditLogMapper);
        when(auditLogMapper.insertLog(any(MedicalAuditLog.class))).thenThrow(new RuntimeException("db down"));

        assertDoesNotThrow(() -> service.login("李医生", "doctor", true));
    }

    @Test
    @DisplayName("T8: 脱敏函数保留首字符")
    void maskNameKeepsFirstChar() {
        assertEquals("王**", MedicalAuditService.maskName("王管理"));
        assertEquals("*", MedicalAuditService.maskName("王"));
        assertEquals("", MedicalAuditService.maskName(""));
    }
    private MedicalActor actor(String role) {
        return MedicalActor.of(profile(role));
    }

}
