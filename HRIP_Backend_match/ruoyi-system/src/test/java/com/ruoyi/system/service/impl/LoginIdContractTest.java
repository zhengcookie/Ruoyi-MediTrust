package com.ruoyi.system.service.impl;

import com.alibaba.fastjson2.JSONObject;
import com.ruoyi.system.domain.Info;
import com.ruoyi.system.domain.MedicalUserProfile;
import com.ruoyi.system.mapper.InfoMapper;
import com.ruoyi.system.mapper.MedicalUserProfileMapper;
import com.ruoyi.system.mapper.SysUserMapper;
import com.ruoyi.system.service.IMedicalIdentityService;
import com.ruoyi.system.service.MedicalAuditService;
import com.ruoyi.system.service.VerificationCodeService;
import com.ruoyi.system.service.blockchain.OnlineDemoAccessGate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.lang.reflect.Field;
import java.math.BigInteger;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * issue #87：注册/登录不再依赖旧 MedicalPlatform 合约。
 * - 新注册使用本地 info 自增 ID（DB 生成），不读链回执/不查链 getUserId
 * - 登录仅按本地账号校验，不再按用户名回退查链
 */
@ExtendWith(MockitoExtension.class)
class LoginIdContractTest {

    @Mock private InfoMapper infoMapper;
    @Mock private MedicalUserProfileMapper profileMapper;
    @Mock private IMedicalIdentityService identityService;
    @Mock private VerificationCodeService verificationCodeService;
    @Mock private SysUserMapper sysUserMapper;
    @Mock private MedicalAuditService auditService;

    private BlockServiceImpl blockService;

    @BeforeEach
    void setUp() throws Exception {
        blockService = new BlockServiceImpl();
        setField(blockService, "infoMapper", infoMapper);
        setField(blockService, "auditService", auditService);
        setField(blockService, "profileMapper", profileMapper);
        setField(blockService, "identityService", identityService);
        setField(blockService, "verificationCodeService", verificationCodeService);
        setField(blockService, "sysUserMapper", sysUserMapper);
        setField(blockService, "onlineDemoAccessGate", new OnlineDemoAccessGate(auditService, true));
        setField(blockService, "appointmentsMapper", mock(com.ruoyi.system.mapper.AppointmentsMapper.class));
        setField(blockService, "medicalRecordMapper", mock(com.ruoyi.system.mapper.MedicalRecordMapper.class));
        setField(blockService, "hospitalMapper", mock(com.ruoyi.system.mapper.HospitalMapper.class));
        setField(blockService, "departmentMapper", mock(com.ruoyi.system.mapper.DepartmentMapper.class));
        setField(blockService, "authorizationMapper", mock(com.ruoyi.system.mapper.MedicalRecordAuthorizationMapper.class));
        setField(blockService, "versionMapper", mock(com.ruoyi.system.mapper.MedicalRecordVersionMapper.class));
        lenient().when(profileMapper.selectByInfoId(any())).thenReturn(null);
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    @Test
    @DisplayName("注册使用本地自增 ID，不调用旧链发号")
    void registerUsesLocalAutoIncrementId() {
        when(verificationCodeService.verify("z@example.com", "123456")).thenReturn(true);
        doAnswer(inv -> {
            Info arg = inv.getArgument(0);
            arg.setId(77L); // 模拟 DB AUTO_INCREMENT 回填
            return 1;
        }).when(infoMapper).insertInfo(any(Info.class));
        MedicalUserProfile profile = new MedicalUserProfile();
        profile.setSysUserId(700L);
        when(identityService.bindAccount(any(Info.class))).thenReturn(profile);
        when(sysUserMapper.selectUserByUserName("zheng")).thenReturn(null);
        when(profileMapper.selectByLegacyLoginName("zheng")).thenReturn(null);

        Info info = new Info();
        info.setName("zheng");
        info.setGender("男");
        info.setAge(BigInteger.valueOf(20));
        info.setUserType(BigInteger.ONE);
        info.setEmail("z@example.com");
        info.setPassword("Passw0rd1");

        JSONObject result = assertDoesNotThrow(() -> blockService.register(info, "123456"));
        assertEquals(200, result.getIntValue("code"), "注册应成功: " + result);
        assertEquals(Long.valueOf(77L), info.getId(), "应使用本地自增 ID");
        verify(infoMapper).insertInfo(any(Info.class));
    }

    @Test
    @DisplayName("登录仅查本地账号：库中不存在时直接 401，不做链上回退")
    void loginReturns401WithoutChainFallbackWhenLocalMissing() {
        when(infoMapper.selectInfoList(any(Info.class))).thenReturn(Collections.emptyList());

        JSONObject result = assertDoesNotThrow(() -> blockService.login("nobody", BigInteger.ONE, "Passw0rd1"));
        assertEquals(401, result.getIntValue("code"), "本地不存在应 401: " + result);
        assertEquals("用户名或密码错误", result.getString("msg"));
        verify(infoMapper, never()).selectInfoById(anyLong());
    }

    @Test
    @DisplayName("在线演示关闭自助注册：register 直接 403，不写库也不发验证码")
    void registerIsRejectedWhenRegistrationDisabled() throws Exception {
        setField(blockService, "onlineDemoAccessGate", new OnlineDemoAccessGate(auditService, false));
        Info info = new Info();
        info.setName("intruder");
        info.setUserType(BigInteger.ONE);
        info.setEmail("intruder@example.com");
        info.setPassword("Passw0rd1");
        JSONObject result = assertDoesNotThrow(() -> blockService.register(info, "123456"));
        assertEquals(403, result.getIntValue("code"), "应拒绝注册: " + result);
        verify(infoMapper, never()).insertInfo(any(Info.class));
        verify(verificationCodeService, never()).verify(anyString(), anyString());
        verify(auditService).accessDenied(eq("anonymous"), eq("register"), anyString());
    }

    @Test
    @DisplayName("在线演示关闭自助注册时 sendCode 与 forgetPassword 同样 403")
    void recoveryEndpointsAreRejectedWhenRegistrationDisabled() throws Exception {
        setField(blockService, "onlineDemoAccessGate", new OnlineDemoAccessGate(auditService, false));
        JSONObject send = assertDoesNotThrow(() -> blockService.sendCode("intruder@example.com"));
        assertEquals(403, send.getIntValue("code"), "应拒绝发送验证码: " + send);
        JSONObject forget = assertDoesNotThrow(() -> blockService.forgetPassword("demo_patient", BigInteger.ONE, "123456", "NewPassw0rd1"));
        assertEquals(403, forget.getIntValue("code"), "应拒绝找回密码: " + forget);
        verify(verificationCodeService, never()).issue(anyString());
        verify(verificationCodeService, never()).verify(anyString(), anyString());
        verify(infoMapper, never()).updateInfo(any(Info.class));
        verify(auditService).accessDenied("anonymous", "sendCode", "在线演示已关闭验证码发送");
        verify(auditService).accessDenied("anonymous", "forgetPassword", "在线演示已关闭找回密码");
    }

    @Test
    @DisplayName("登录本地账号密码正确时成功，不依赖链")
    void loginSucceedsWithLocalAccountOnly() {
        Info row = new Info();
        row.setId(55L);
        row.setName("zheng");
        row.setPassword("Passw0rd1");
        row.setUserType(BigInteger.ONE);
        row.setEmail("z@example.com");
        when(infoMapper.selectInfoList(any(Info.class))).thenReturn(Collections.singletonList(row));

        JSONObject result = assertDoesNotThrow(() -> blockService.login("zheng", BigInteger.ONE, "Passw0rd1"));
        assertEquals(200, result.getIntValue("code"), "本地登录应成功: " + result);
        assertEquals(55, result.getIntValue("id"));
    }
}
