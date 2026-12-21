package com.ruoyi.system.service.impl;

import com.alibaba.fastjson2.JSONObject;
import com.ruoyi.common.core.domain.entity.SysRole;
import com.ruoyi.common.core.domain.entity.SysUser;
import com.ruoyi.system.domain.Info;
import com.ruoyi.system.domain.MedicalUserProfile;
import com.ruoyi.system.mapper.AppointmentsMapper;
import com.ruoyi.system.mapper.DepartmentMapper;
import com.ruoyi.system.mapper.HospitalMapper;
import com.ruoyi.system.mapper.InfoMapper;
import com.ruoyi.system.mapper.MedicalRecordAuthorizationMapper;
import com.ruoyi.system.mapper.MedicalRecordMapper;
import com.ruoyi.system.mapper.MedicalRecordVersionMapper;
import com.ruoyi.system.mapper.MedicalUserProfileMapper;
import com.ruoyi.system.mapper.SysRoleMapper;
import com.ruoyi.system.mapper.SysUserMapper;
import com.ruoyi.system.mapper.SysUserRoleMapper;
import com.ruoyi.system.service.MedicalAuditService;
import com.ruoyi.system.service.VerificationCodeService;
import com.ruoyi.system.service.blockchain.OnlineDemoAccessGate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.lang.reflect.Field;
import java.math.BigInteger;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * issue #82：合法长邮箱（31-50 字符）必须是可用登录名。
 *
 * <p>历史上 {@code sys_user.user_name} 只有 VARCHAR(30)，而医疗注册把邮箱原样写成登录名
 * （{@link MedicalIdentityServiceImpl#findOrCreateSysUser}），31 字符以上的邮箱在身份绑定阶段
 * 触发 {@code Data too long for column 'user_name'}，注册整体回滚并返回 400。
 * 这些用例锁定两件事：上限常量/@Size/列宽一致为 50，且整条注册链路把完整邮箱写入 user_name；
 * 超长（> 50）在落库和发验证码之前就被明确拒绝。
 */
@ExtendWith(MockitoExtension.class)
class LongEmailRegistrationTest {

    private static final String CODE = "123456";
    private static final String PASSWORD = "Passw0rd1";

    @Mock private InfoMapper infoMapper;
    @Mock private MedicalUserProfileMapper profileMapper;
    @Mock private SysUserMapper sysUserMapper;
    @Mock private SysUserRoleMapper sysUserRoleMapper;
    @Mock private SysRoleMapper roleMapper;
    @Mock private VerificationCodeService verificationCodeService;
    @Mock private MedicalAuditService auditService;

    private BlockServiceImpl blockService;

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
        MedicalIdentityServiceImpl identityService = new MedicalIdentityServiceImpl();
        setField(identityService, "profileMapper", profileMapper);
        setField(identityService, "sysUserMapper", sysUserMapper);
        setField(identityService, "sysUserRoleMapper", sysUserRoleMapper);
        setField(identityService, "roleMapper", roleMapper);

        blockService = new BlockServiceImpl();
        setField(blockService, "infoMapper", infoMapper);
        setField(blockService, "auditService", auditService);
        // #92: 普通部署（注册开放）下 gate 放行，保持本测试原有的注册成功路径。
        setField(blockService, "onlineDemoAccessGate", new OnlineDemoAccessGate(auditService, true));
        setField(blockService, "profileMapper", profileMapper);
        setField(blockService, "identityService", identityService);
        setField(blockService, "verificationCodeService", verificationCodeService);
        setField(blockService, "sysUserMapper", sysUserMapper);
        setField(blockService, "appointmentsMapper", mock(AppointmentsMapper.class));
        setField(blockService, "medicalRecordMapper", mock(MedicalRecordMapper.class));
        setField(blockService, "hospitalMapper", mock(HospitalMapper.class));
        setField(blockService, "departmentMapper", mock(DepartmentMapper.class));
        setField(blockService, "authorizationMapper", mock(MedicalRecordAuthorizationMapper.class));
        setField(blockService, "versionMapper", mock(MedicalRecordVersionMapper.class));
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private Info newInfo(String email) {
        Info info = new Info();
        info.setName("长邮箱用户");
        info.setGender("男");
        info.setAge(BigInteger.valueOf(30));
        info.setUserType(BigInteger.ONE);
        info.setEmail(email);
        info.setPassword(PASSWORD);
        return info;
    }

    private void stubSuccessfulProvisioning(String email) {
        when(verificationCodeService.verify(email, CODE)).thenReturn(true);
        doAnswer(inv -> {
            Info arg = inv.getArgument(0);
            arg.setId(901L); // 模拟 info 表 AUTO_INCREMENT 回填
            return 1;
        }).when(infoMapper).insertInfo(any(Info.class));
        when(profileMapper.selectByInfoId(901L)).thenReturn(null);
        when(sysUserMapper.selectUserByUserName(anyString())).thenReturn(null);
        doAnswer(inv -> {
            SysUser arg = inv.getArgument(0);
            arg.setUserId(777L); // 模拟 sys_user AUTO_INCREMENT 回填
            return 1;
        }).when(sysUserMapper).insertUser(any(SysUser.class));
        SysRole patient = new SysRole();
        patient.setRoleId(100L);
        patient.setRoleKey("patient");
        patient.setStatus("0");
        when(roleMapper.selectRoleAll()).thenReturn(Collections.singletonList(patient));
        when(roleMapper.selectRolePermissionByUserId(777L)).thenReturn(Collections.emptyList());
        when(sysUserRoleMapper.insertUserRole(777L, 100L)).thenReturn(1);
        when(profileMapper.insertProfile(any(MedicalUserProfile.class))).thenReturn(1);
        when(profileMapper.selectByLegacyLoginName(anyString())).thenReturn(null);
        when(profileMapper.updateProfile(any(MedicalUserProfile.class))).thenReturn(1);
    }

    @ParameterizedTest(name = "{0} 字符邮箱可注册，登录名保存完整邮箱")
    @ValueSource(ints = {31, 44, 50})
    @DisplayName("#82: 31/44/50 字符合法邮箱注册成功，sys_user.user_name 与 email 均为完整邮箱")
    void registersLongEmailWithFullLoginName(int length) {
        String email = emailOfLength(length);
        stubSuccessfulProvisioning(email);

        JSONObject result = assertDoesNotThrow(() -> blockService.register(newInfo(email), CODE));

        assertEquals(200, result.getIntValue("code"), "长邮箱注册应成功: " + result);
        assertEquals(901, result.getIntValue("id"), "返回本地自增 info.id");

        ArgumentCaptor<SysUser> userCaptor = ArgumentCaptor.forClass(SysUser.class);
        verify(sysUserMapper).insertUser(userCaptor.capture());
        SysUser created = userCaptor.getValue();
        assertEquals(email, created.getUserName(), "user_name 必须是完整邮箱，不能被截断");
        assertEquals(length, created.getUserName().length());
        assertEquals(email, created.getEmail(), "sys_user.email 必须保存完整邮箱");
        assertEquals(777L, created.getUserId());

        ArgumentCaptor<MedicalUserProfile> profileCaptor = ArgumentCaptor.forClass(MedicalUserProfile.class);
        verify(profileMapper).insertProfile(profileCaptor.capture());
        MedicalUserProfile profile = profileCaptor.getValue();
        assertEquals(777L, profile.getSysUserId());
        assertEquals(901L, profile.getInfoId());
        assertEquals("patient", profile.getMedicalRole());
        verify(sysUserRoleMapper).insertUserRole(777L, 100L);
    }

    @Test
    @DisplayName("#82: 51 字符邮箱在发验证码/落库之前被 400 拒绝，不产生半成品账号")
    void rejectsOverlongEmailBeforeAnySideEffect() {
        String email = emailOfLength(51);

        JSONObject result = assertDoesNotThrow(() -> blockService.register(newInfo(email), CODE));

        assertEquals(400, result.getIntValue("code"), "超长邮箱应被拒绝: " + result);
        assertEquals("邮箱长度不能超过50个字符", result.getString("msg"));
        verifyNoInteractions(verificationCodeService);
        verify(infoMapper, never()).insertInfo(any(Info.class));
        verify(sysUserMapper, never()).insertUser(any(SysUser.class));
        verify(profileMapper, never()).insertProfile(any(MedicalUserProfile.class));
    }

    @Test
    @DisplayName("#82: 发验证码同样以 50 为上限，51 字符直接 400 且不签发验证码")
    void sendCodeRejectsOverlongEmail() {
        JSONObject result = assertDoesNotThrow(() -> blockService.sendCode(emailOfLength(51)));

        assertEquals(400, result.getIntValue("code"));
        assertEquals("邮箱长度不能超过50个字符", result.getString("msg"));
        verify(verificationCodeService, never()).issue(anyString());
    }

    @Test
    @DisplayName("#82: 50 字符邮箱可正常签发验证码")
    void sendCodeAcceptsFiftyCharacterEmail() {
        String email = emailOfLength(50);
        when(verificationCodeService.issue(email)).thenReturn("654321");
        when(verificationCodeService.isExposeEnabled()).thenReturn(false);

        JSONObject result = assertDoesNotThrow(() -> blockService.sendCode(email));

        assertEquals(200, result.getIntValue("code"), "50 字符邮箱应可发码: " + result);
        assertTrue(result.getString("msg").contains("验证码已发送至"), result.getString("msg"));
        assertFalse(result.containsKey("verificationCode"), "默认不得回传验证码明文");
        verify(verificationCodeService).issue(email);
    }
}
