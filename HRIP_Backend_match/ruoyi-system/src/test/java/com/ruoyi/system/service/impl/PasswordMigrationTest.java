package com.ruoyi.system.service.impl;

import com.ruoyi.common.utils.SecurityUtils;
import com.ruoyi.system.domain.Info;
import com.ruoyi.system.mapper.InfoMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;

import java.lang.reflect.Field;
import java.math.BigInteger;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 密码哈希迁移的关键不变量（issue #1 的衍生安全议题）在 issue #87 后仍成立：
 * 1. 存量明文密码仍能登录（本地校验，不依赖旧链回退）
 * 2. 首次成功登录后自动升级为 BCrypt
 * 3. 已是 BCrypt 的记录走哈希比对
 * 4. 错误密码仍然拒绝
 */
@ExtendWith(MockitoExtension.class)
class PasswordMigrationTest {

    @Mock private InfoMapper infoMapper;

    private BlockServiceImpl svc;

    @BeforeEach
    void setUp() throws Exception {
        svc = new BlockServiceImpl();
        set(svc, "infoMapper", infoMapper);
        set(svc, "auditService", Mockito.mock(com.ruoyi.system.service.MedicalAuditService.class));
        set(svc, "profileMapper", Mockito.mock(com.ruoyi.system.mapper.MedicalUserProfileMapper.class));
        set(svc, "identityService", Mockito.mock(com.ruoyi.system.service.IMedicalIdentityService.class));
        set(svc, "verificationCodeService", Mockito.mock(com.ruoyi.system.service.VerificationCodeService.class));
        set(svc, "sysUserMapper", Mockito.mock(com.ruoyi.system.mapper.SysUserMapper.class));
        set(svc, "appointmentsMapper", Mockito.mock(com.ruoyi.system.mapper.AppointmentsMapper.class));
        set(svc, "medicalRecordMapper", Mockito.mock(com.ruoyi.system.mapper.MedicalRecordMapper.class));
        set(svc, "hospitalMapper", Mockito.mock(com.ruoyi.system.mapper.HospitalMapper.class));
        set(svc, "departmentMapper", Mockito.mock(com.ruoyi.system.mapper.DepartmentMapper.class));
        set(svc, "authorizationMapper", Mockito.mock(com.ruoyi.system.mapper.MedicalRecordAuthorizationMapper.class));
        set(svc, "versionMapper", Mockito.mock(com.ruoyi.system.mapper.MedicalRecordVersionMapper.class));
        lenient().when(infoMapper.selectInfoList(any(Info.class))).thenReturn(Collections.emptyList());
    }

    private static void set(Object t, String f, Object v) throws Exception {
        Field x = t.getClass().getDeclaredField(f);
        x.setAccessible(true);
        x.set(t, v);
    }

    private Info localRow(String password) {
        Info row = new Info();
        row.setId(3L);
        row.setName("zheng");
        row.setPassword(password);
        row.setUserType(BigInteger.ONE);
        row.setEmail("e@x.com");
        return row;
    }

    @Test
    @DisplayName("存量明文密码仍能登录（本地校验，不查链）")
    void legacyPlaintextStillLogsIn() {
        Info row = localRow("Zkl25520");
        when(infoMapper.selectInfoList(any(Info.class))).thenReturn(Collections.singletonList(row));

        com.alibaba.fastjson2.JSONObject out = svc.login("zheng", BigInteger.ONE, "Zkl25520");
        assertEquals(200, out.getIntValue("code"), "存量明文密码必须仍可登录: " + out);
        verify(infoMapper, never()).selectInfoById(anyLong());
    }

    @Test
    @DisplayName("明文登录成功后自动升级为 BCrypt")
    void plaintextUpgradedOnLogin() {
        Info row = localRow("Zkl25520");
        when(infoMapper.selectInfoList(any(Info.class))).thenReturn(Collections.singletonList(row));

        svc.login("zheng", BigInteger.ONE, "Zkl25520");

        assertTrue(row.getPassword().startsWith("$2"), "登录后应升级为 BCrypt，实际: " + row.getPassword());
        verify(infoMapper, atLeastOnce()).updateInfo(argThat(i -> i.getPassword() != null && i.getPassword().startsWith("$2")));
    }

    @Test
    @DisplayName("已是 BCrypt 的记录走哈希比对，错密拒绝")
    void bcryptRecordVerifies() {
        Info row = localRow(SecurityUtils.encryptPassword("Zkl25520"));
        when(infoMapper.selectInfoList(any(Info.class))).thenReturn(Collections.singletonList(row));

        com.alibaba.fastjson2.JSONObject ok = svc.login("zheng", BigInteger.ONE, "Zkl25520");
        assertEquals(200, ok.getIntValue("code"));
        com.alibaba.fastjson2.JSONObject bad = svc.login("zheng", BigInteger.ONE, "wrongpw");
        assertEquals(401, bad.getIntValue("code"), "BCrypt 记录也必须拒绝错误密码");
    }
}
