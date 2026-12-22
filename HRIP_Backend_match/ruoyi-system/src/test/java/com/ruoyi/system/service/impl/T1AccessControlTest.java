package com.ruoyi.system.service.impl;

import com.ruoyi.system.domain.MedicalActor;
import com.alibaba.fastjson2.JSONObject;
import com.ruoyi.common.utils.SecurityUtils;
import com.ruoyi.system.domain.Appointments;
import com.ruoyi.system.domain.Info;
import com.ruoyi.system.domain.MedicalRecord;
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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;

import java.lang.reflect.Field;
import java.math.BigInteger;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * T1 行为不变量（issue #15）：
 * <ul>
 *   <li>CODE-01：/sendCode 默认不在响应体里回传验证码；</li>
 *   <li>CODE-02：验证码错误时不得重置密码，也不得写库；</li>
 *   <li>PWD-01：重置密码落库必须是 BCrypt，且同步认证主体；</li>
 *   <li>IDOR-01：请求方无法通过参数冒充别人，服务层按 token 身份判归属。</li>
 * </ul>
 */
@ExtendWith(MockitoExtension.class)
class T1AccessControlTest {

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
    private MockedStatic<SecurityUtils> securityUtils;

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
securityUtils = Mockito.mockStatic(SecurityUtils.class);
    }

    @AfterEach
    void tearDown() {
        securityUtils.close();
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

    @Test
    @DisplayName("CODE-01：默认响应体不含验证码值")
    void sendCodeDoesNotEchoCode() {
        when(verificationCodeService.issue("patient@example.com")).thenReturn("123456");
        when(verificationCodeService.isExposeEnabled()).thenReturn(false);

        JSONObject out = svc.sendCode("patient@example.com");

        assertEquals(200, out.getIntValue("code"));
        assertFalse(out.containsKey("verificationCode"), "响应体不能回传验证码，实际: " + out);
        assertFalse(out.toJSONString().contains("123456"), "响应体任何位置都不能出现验证码: " + out);
    }

    @Test
    @DisplayName("CODE-02：验证码错误时拒绝重置，且不写库")
    void forgetPasswordRejectsWrongCode() {
        Info account = new Info();
        account.setId(3L);
        account.setName("zheng");
        account.setEmail("z@example.com");
        account.setUserType(BigInteger.ONE);
        when(infoMapper.selectInfoList(any())).thenReturn(Collections.singletonList(account));
        when(verificationCodeService.verify("z@example.com", "000000")).thenReturn(false);

        JSONObject out = svc.forgetPassword("zheng", BigInteger.ONE, "000000", "NewPass123");

        assertEquals(400, out.getIntValue("code"));
        verify(infoMapper, never()).updateInfo(any());
    }

    @Test
    @DisplayName("PWD-01：验证码正确时重置为 BCrypt，并同步 sys_user")
    void forgetPasswordStoresBcrypt() {
        Info account = new Info();
        account.setId(3L);
        account.setName("zheng");
        account.setEmail("z@example.com");
        account.setPassword("$2a$10$oldoldoldoldoldoldoldoldoldoldoldoldoldoldoldoldoldold");
        account.setUserType(BigInteger.ONE);
        when(infoMapper.selectInfoList(any())).thenReturn(Collections.singletonList(account));
        when(verificationCodeService.verify("z@example.com", "123456")).thenReturn(true);
        MedicalUserProfile p = profile(3L, "patient", "zheng");
        when(profileMapper.selectByInfoId(3L)).thenReturn(p);
        securityUtils.when(() -> SecurityUtils.encryptPassword("NewPass123"))
                .thenAnswer(inv -> new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder()
                        .encode(inv.getArgument(0)));

        JSONObject out = svc.forgetPassword("zheng", BigInteger.ONE, "123456", "NewPass123");

        assertEquals(200, out.getIntValue("code"));
        verify(infoMapper).updateInfo(argThat(i -> i.getPassword() != null
                && i.getPassword().startsWith("$2")
                && !"NewPass123".equals(i.getPassword())));
        verify(sysUserMapper).updateUser(argThat(u -> u.getPassword() != null && u.getPassword().startsWith("$2")));
    }

    @Test
    @DisplayName("IDOR-01：患者读取他人病历被拒绝（403）")
    void patientCannotReadOthersRecord() {
        MedicalActor me = actor(3L, "patient", "张三");
        when(actorResolver.current()).thenReturn(me);
        MedicalRecord others = new MedicalRecord();
        others.setId(9L);
        others.setPatientId(100L);
        others.setPatientSysUserId(100L);
        others.setDoctorId(5L);
        others.setDoctorSysUserId(5L);
        others.setPatientName("李四");
        others.setDoctorName("李医生");
        when(medicalRecordMapper.selectMedicalRecordById(9L)).thenReturn(others);

        JSONObject out = svc.getMedicalRecordByIdentityNumber(BigInteger.valueOf(9));

        assertEquals(403, out.getIntValue("code"), "跨患者读取必须被拒绝，实际: " + out);
        assertFalse(out.containsKey("currentMedicalHistory"), "拒绝时不能带出病历正文");
    }

    @Test
    @DisplayName("IDOR-01：患者列表查询按 token 身份过滤，不用请求参数")
    void appointmentListUsesTokenIdentity() {
        MedicalActor me = actor(3L, "patient", "张三");
        when(actorResolver.current()).thenReturn(me);
        when(appointmentsMapper.selectAppointmentsByPatientSysUserId(3L)).thenReturn(Collections.emptyList());

        svc.getAppointmentsList();

        verify(appointmentsMapper).selectAppointmentsByPatientSysUserId(3L);
        verify(appointmentsMapper, never()).selectAppointmentList(any());
    }

    @Test
    @DisplayName("医生无法查看非本人主治的预约（403）")
    void doctorCannotViewOthersAppointment() {
        MedicalActor me = actor(5L, "doctor", "李医生");
        when(actorResolver.current()).thenReturn(me);
        Appointments appointment = new Appointments();
        appointment.setId(11L);
        appointment.setPatientId(3L);
        appointment.setPatientSysUserId(3L);
        appointment.setDoctorId(66L);
        appointment.setDoctorSysUserId(66L);
        appointment.setPatientName("张三");
        appointment.setDoctorName("王医生");
        when(appointmentsMapper.selectAppointmentById(11L)).thenReturn(appointment);

        JSONObject out = svc.getSickAppointment(BigInteger.valueOf(11));

        assertEquals(403, out.getIntValue("code"));
    }

    @Test
    @DisplayName("更新档案忽略客户端传入的 id/name/userType（防提权）")
    void updateInfoWhitelistsFields() {
        MedicalActor me = actor(3L, "patient", "张三");
        when(actorResolver.current()).thenReturn(me);
        Info current = new Info();
        current.setId(3L);
        current.setName("张三");
        current.setUserType(BigInteger.ONE);
        when(infoMapper.selectInfoById(3L)).thenReturn(current);

        Info patch = new Info();
        patch.setId(999L);
        patch.setName("李四");
        patch.setUserType(BigInteger.valueOf(3));
        patch.setGender("女");

        JSONObject out = svc.updateInfo(patch);

        assertEquals(200, out.getIntValue("code"));
        verify(infoMapper).updateInfo(argThat(i -> Long.valueOf(3L).equals(i.getId())
                && i.getName() == null
                && i.getUserType() == null
                && "女".equals(i.getGender())));
    }

    @Test
    @DisplayName("未绑定医疗身份时业务接口直接拒绝，不回退到匿名")
    void unboundAccountIsRejected() {
        when(actorResolver.current())
                .thenThrow(new com.ruoyi.common.exception.ServiceException("当前账号未绑定医疗身份",
                        com.ruoyi.common.constant.HttpStatus.FORBIDDEN));

        com.ruoyi.common.exception.ServiceException ex = assertThrows(
                com.ruoyi.common.exception.ServiceException.class, () -> svc.getInfo());

        // GlobalExceptionHandler 把 ServiceException 的 code 原样写进 AjaxResult.code
        assertEquals(403, ex.getCode().intValue(), "未绑定身份必须是 403，实际: " + ex.getCode());
    }

    @Test
    @DisplayName("链不可用时链上元数据接口降级而不是报错")
    void blockchainInfoDegradesGracefully() {
        when(client.getBlockNumber()).thenThrow(new RuntimeException("node down"));

        java.util.Map<String, Object> info = svc.getBlockchainInfo();

        assertNotNull(info);
        assertEquals(Boolean.FALSE, info.get("available"));
        assertEquals(0, ((Number) info.get("blockNumber")).intValue());
    }

    @Test
    @DisplayName("图片接口已下线，不再可能读到服务器任意文件")
    void imageEndpointIsGone() {
        assertEquals(404, svc.getImage("/etc/passwd").getStatusCodeValue());
    }
    private MedicalActor actor(long infoId, String role, String realName) {
        return MedicalActor.of(profile(infoId, role, realName));
    }

}
