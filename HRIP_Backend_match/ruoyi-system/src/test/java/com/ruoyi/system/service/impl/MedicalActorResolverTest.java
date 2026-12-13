package com.ruoyi.system.service.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.Collections;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;

import com.ruoyi.common.constant.HttpStatus;
import com.ruoyi.common.core.domain.entity.SysRole;
import com.ruoyi.common.core.domain.entity.SysUser;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.utils.SecurityUtils;
import com.ruoyi.system.domain.MedicalActor;
import com.ruoyi.system.domain.MedicalUserProfile;
import com.ruoyi.system.mapper.MedicalUserProfileMapper;
import com.ruoyi.system.mapper.SysRoleMapper;
import com.ruoyi.system.mapper.SysUserMapper;

/**
 * 身份缝 fail-closed 契约（issue #61）。
 *
 * <p>每一条断言对应一种「不能让请求继续走下去」的档案状态：没有上下文、没有档案、
 * 档案不完整、停用、认证主体缺失、角色冲突、医生未完成链上绑定。
 * 这些分支一旦放宽，等于把判权交回给调用方。
 */
@ExtendWith(MockitoExtension.class)
class MedicalActorResolverTest {

    @Mock private MedicalUserProfileMapper profileMapper;
    @Mock private SysUserMapper sysUserMapper;
    @Mock private SysRoleMapper roleMapper;

    private MedicalActorResolverImpl resolver;
    private MockedStatic<SecurityUtils> securityUtils;

    @BeforeEach
    void setUp() throws Exception {
        resolver = new MedicalActorResolverImpl();
        set("profileMapper", profileMapper);
        set("sysUserMapper", sysUserMapper);
        set("roleMapper", roleMapper);
        securityUtils = Mockito.mockStatic(SecurityUtils.class);
    }

    @AfterEach
    void tearDown() {
        securityUtils.close();
    }

    private void set(String name, Object value) throws Exception {
        Field field = MedicalActorResolverImpl.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(resolver, value);
    }

    private MedicalUserProfile profile(long sysUserId, String role) {
        MedicalUserProfile p = new MedicalUserProfile();
        p.setSysUserId(sysUserId);
        p.setInfoId(sysUserId + 100);
        p.setMedicalRole(role);
        p.setRealName("王医生");
        p.setStatus("0");
        p.setChainUserId(sysUserId + 100);
        return p;
    }

    private SysUser sysUser(long id, String name) {
        SysUser u = new SysUser();
        u.setUserId(id);
        u.setUserName(name);
        u.setDeptId(1L);
        return u;
    }

    private SysRole role(String key) {
        SysRole r = new SysRole();
        r.setRoleKey(key);
        return r;
    }

    private int codeOf(ServiceException e) {
        return e.getCode() == null ? 0 : e.getCode();
    }

    @Test
    @DisplayName("无认证上下文：401，不落到匿名身份")
    void rejectsWithoutAuthContext() {
        securityUtils.when(SecurityUtils::getUserId)
                .thenThrow(new ServiceException("获取用户ID异常", HttpStatus.UNAUTHORIZED));

        ServiceException e = assertThrows(ServiceException.class, () -> resolver.current());
        assertEquals(HttpStatus.UNAUTHORIZED, codeOf(e));
    }

    @Test
    @DisplayName("无医疗档案：403")
    void rejectsWithoutProfile() {
        when(profileMapper.selectBySysUserId(7L)).thenReturn(null);

        ServiceException e = assertThrows(ServiceException.class, () -> resolver.resolve(7L));
        assertEquals(HttpStatus.FORBIDDEN, codeOf(e));
        assertEquals("当前账号未绑定医疗身份，请重新登录", e.getMessage());
    }

    @Test
    @DisplayName("档案不完整（缺真实姓名）：403")
    void rejectsIncompleteProfile() {
        MedicalUserProfile p = profile(7L, "doctor");
        p.setRealName("");
        when(profileMapper.selectBySysUserId(7L)).thenReturn(p);

        ServiceException e = assertThrows(ServiceException.class, () -> resolver.resolve(7L));
        assertEquals(HttpStatus.FORBIDDEN, codeOf(e));
        assertEquals("医疗身份档案不完整，请联系管理员", e.getMessage());
    }

    @Test
    @DisplayName("档案角色不在已知集合：403")
    void rejectsUnknownRole() {
        MedicalUserProfile p = profile(7L, "superuser");
        when(profileMapper.selectBySysUserId(7L)).thenReturn(p);

        ServiceException e = assertThrows(ServiceException.class, () -> resolver.resolve(7L));
        assertEquals(HttpStatus.FORBIDDEN, codeOf(e));
    }

    @Test
    @DisplayName("档案停用：403")
    void rejectsDisabledProfile() {
        MedicalUserProfile p = profile(7L, "doctor");
        p.setStatus("1");
        when(profileMapper.selectBySysUserId(7L)).thenReturn(p);

        ServiceException e = assertThrows(ServiceException.class, () -> resolver.resolve(7L));
        assertEquals(HttpStatus.FORBIDDEN, codeOf(e));
        assertEquals("医疗身份已停用", e.getMessage());
    }

    @Test
    @DisplayName("档案指向的认证主体不存在：403")
    void rejectsMissingSysUser() {
        when(profileMapper.selectBySysUserId(7L)).thenReturn(profile(7L, "patient"));
        when(sysUserMapper.selectUserById(7L)).thenReturn(null);

        ServiceException e = assertThrows(ServiceException.class, () -> resolver.resolve(7L));
        assertEquals(HttpStatus.FORBIDDEN, codeOf(e));
        assertEquals("医疗身份档案与认证主体不一致，请联系管理员", e.getMessage());
    }

    @Test
    @DisplayName("授权角色与医疗角色冲突：403（角色只认数据库，不认 token 载荷）")
    void rejectsRoleConflict() {
        when(profileMapper.selectBySysUserId(7L)).thenReturn(profile(7L, "doctor"));
        when(sysUserMapper.selectUserById(7L)).thenReturn(sysUser(7L, "doc"));
        when(roleMapper.selectRolePermissionByUserId(7L)).thenReturn(Collections.singletonList(role("patient")));

        ServiceException e = assertThrows(ServiceException.class, () -> resolver.resolve(7L));
        assertEquals(HttpStatus.FORBIDDEN, codeOf(e));
        assertEquals("医疗身份角色与授权角色冲突，请联系管理员", e.getMessage());
    }

    @Test
    @DisplayName("医生未完成链上绑定：403（chain_address 为空不算，只看 chain_user_id）")
    void rejectsUnboundDoctor() {
        MedicalUserProfile p = profile(7L, "doctor");
        p.setChainUserId(null);
        p.setChainAddress(null);
        when(profileMapper.selectBySysUserId(7L)).thenReturn(p);
        when(sysUserMapper.selectUserById(7L)).thenReturn(sysUser(7L, "doc"));
        when(roleMapper.selectRolePermissionByUserId(7L)).thenReturn(Collections.singletonList(role("doctor")));

        ServiceException e = assertThrows(ServiceException.class, () -> resolver.resolve(7L));
        assertEquals(HttpStatus.FORBIDDEN, codeOf(e));
        assertEquals("医疗身份未完成链上绑定，请联系管理员", e.getMessage());
    }

    @Test
    @DisplayName("医生 + 角色一致 + 已绑定：返回 Actor，携带认证主体信息")
    void resolvesDoctorHappyPath() {
        when(profileMapper.selectBySysUserId(7L)).thenReturn(profile(7L, "doctor"));
        when(sysUserMapper.selectUserById(7L)).thenReturn(sysUser(7L, "doc"));
        when(roleMapper.selectRolePermissionByUserId(7L))
                .thenReturn(Arrays.asList(role("doctor"), role("common")));

        MedicalActor actor = resolver.resolve(7L);

        assertEquals(Long.valueOf(7L), actor.getSysUserId());
        assertEquals(Long.valueOf(107L), actor.getInfoId());
        assertEquals("doc", actor.getUsername());
        assertEquals(true, actor.isDoctor());
        assertEquals(true, actor.hasSysRole("doctor"));
    }

    @Test
    @DisplayName("患者不需要链上绑定即可解析")
    void patientNeedsNoChainBinding() {
        MedicalUserProfile p = profile(7L, "patient");
        p.setChainUserId(null);
        when(profileMapper.selectBySysUserId(7L)).thenReturn(p);
        when(sysUserMapper.selectUserById(7L)).thenReturn(sysUser(7L, "pat"));
        when(roleMapper.selectRolePermissionByUserId(7L)).thenReturn(Collections.singletonList(role("patient")));

        MedicalActor actor = resolver.resolve(7L);
        assertEquals(true, actor.isPatient());
    }

    @Test
    @DisplayName("历史登录名：空/未命中/停用一律返回 null，绝不猜账号")
    void legacyLoginNameLookupFailsClosed() {
        assertNull(resolver.resolveSysUserIdByLegacyLoginName(null));
        assertNull(resolver.resolveSysUserIdByLegacyLoginName("  "));

        when(profileMapper.selectByLegacyLoginName("nobody")).thenReturn(null);
        assertNull(resolver.resolveSysUserIdByLegacyLoginName("nobody"));

        MedicalUserProfile disabled = profile(9L, "patient");
        disabled.setStatus("1");
        when(profileMapper.selectByLegacyLoginName("stopped")).thenReturn(disabled);
        assertNull(resolver.resolveSysUserIdByLegacyLoginName("stopped"));

        when(profileMapper.selectByLegacyLoginName("zheng")).thenReturn(profile(8L, "patient"));
        assertEquals(Long.valueOf(8L), resolver.resolveSysUserIdByLegacyLoginName("zheng"));
    }
}
