package com.ruoyi.framework.web.service;

import com.alibaba.fastjson2.JSONObject;
import com.ruoyi.common.core.domain.entity.SysUser;
import com.ruoyi.system.domain.MedicalUserProfile;
import com.ruoyi.system.mapper.MedicalUserProfileMapper;
import com.ruoyi.system.mapper.SysUserMapper;
import com.ruoyi.system.service.MedicalActorResolver;
import com.ruoyi.system.service.MedicalAuditService;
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
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/**
 * issue #82：50 字符邮箱作为登录名，必须能走完整条医疗登录链路。
 *
 * <p>{@link SysLoginServiceUsernameLengthTest} 只证明 {@code loginPreCheck} 放行；这里补上
 * {@link MedicalLoginService#login} → {@code resolveSubject} → {@code selectUserByUserName} 这一段，
 * 确认长邮箱不会在认证链入口被截断或改名，返回值里的 username 仍是完整邮箱。
 */
@ExtendWith(MockitoExtension.class)
class MedicalLoginServiceLongEmailTest {

    private static final String PASSWORD = "Passw0rd1";

    @Mock private SysLoginService sysLoginService;
    @Mock private SysUserMapper sysUserMapper;
    @Mock private MedicalUserProfileMapper profileMapper;
    @Mock private MedicalActorResolver actorResolver;
    @Mock private SysPermissionService permissionService;
    @Mock private MedicalAuditService auditService;

    private MedicalLoginService loginService;

    /** 邮箱总长度恰好为 length 的合法地址（local part 用 a 填充）。 */
    private static String emailOfLength(int length) {
        String domain = "@example.com";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < length - domain.length(); i++) {
            sb.append('a');
        }
        String email = sb.append(domain).toString();
        assertEquals(length, email.length(), "测试数据长度");
        return email;
    }

    @BeforeEach
    void setUp() throws Exception {
        loginService = new MedicalLoginService();
        setField("sysLoginService", sysLoginService);
        setField("sysUserMapper", sysUserMapper);
        setField("profileMapper", profileMapper);
        setField("actorResolver", actorResolver);
        setField("permissionService", permissionService);
        setField("auditService", auditService);
    }

    private void setField(String name, Object value) throws Exception {
        Field field = MedicalLoginService.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(loginService, value);
    }

    @Test
    @DisplayName("#82: 50 字符邮箱登录成功，认证链收到的用户名是完整邮箱而不是截断值")
    void fiftyCharacterEmailLogsInWithFullLoginName() {
        String email = emailOfLength(50);
        SysUser stored = new SysUser();
        stored.setUserId(777L);
        stored.setUserName(email);
        stored.setNickName("长邮箱用户");
        when(sysUserMapper.selectUserByUserName(email)).thenReturn(stored);
        when(sysLoginService.login(email, PASSWORD, "captcha", "uuid-82")).thenReturn("token-82");

        MedicalUserProfile profile = new MedicalUserProfile();
        profile.setSysUserId(777L);
        profile.setInfoId(901L);
        profile.setMedicalRole("patient");
        profile.setStatus("0");
        when(profileMapper.selectBySysUserId(777L)).thenReturn(profile);
        when(permissionService.getRolePermission(stored)).thenReturn(Collections.singleton("patient"));

        JSONObject out = assertDoesNotThrow(
                () -> loginService.login(email, BigInteger.ONE, PASSWORD, "captcha", "uuid-82"));

        assertEquals(200, out.getIntValue("code"), out.toString());
        assertEquals(email, out.getString("username"), "返回的登录名必须是完整邮箱");
        assertEquals(50, out.getString("username").length());
        assertEquals(777L, out.getLongValue("sysUserId"));
        assertEquals(Collections.singleton("patient"), out.get("roles"));
        verify(sysLoginService).login(email, PASSWORD, "captcha", "uuid-82");
        verify(auditService).login(email, "patient", true);
    }

    @Test
    @DisplayName("#82: 51 字符邮箱不会因截断命中 50 字符账号，按「账号不存在」统一拒绝")
    void overlongEmailDoesNotCollideWithStoredAccount() {
        String longEmail = emailOfLength(51);
        when(sysUserMapper.selectUserByUserName(longEmail)).thenReturn(null);
        when(actorResolver.resolveSysUserIdByLegacyLoginName(longEmail)).thenReturn(null);

        JSONObject out = assertDoesNotThrow(
                () -> loginService.login(longEmail, BigInteger.ONE, PASSWORD, "captcha", "uuid-82"));

        assertEquals(401, out.getIntValue("code"));
        assertEquals("用户名或密码错误", out.getString("msg"));
        verifyNoInteractions(sysLoginService);
        verify(auditService).login(longEmail, "patient", false);
    }
}
