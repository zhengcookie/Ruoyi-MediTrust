package com.ruoyi.system.guideline;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.util.Arrays;
import java.util.Collections;
import com.ruoyi.common.core.domain.entity.SysRole;
import com.ruoyi.common.core.domain.entity.SysUser;
import com.ruoyi.common.core.domain.model.LoginUser;
import com.ruoyi.system.mapper.SysRoleMapper;
import com.ruoyi.system.mapper.SysUserMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

class GuidelineSecurityTest {
    private final SysUserMapper userMapper = mock(SysUserMapper.class);
    private final SysRoleMapper roleMapper = mock(SysRoleMapper.class);
    private final GuidelineSecurity dbSecurity = new GuidelineSecurity(userMapper, roleMapper);
    private final GuidelineSecurity security = new GuidelineSecurity((login, key) ->
            GuidelineSecurity.hasEnabledRole(login.getUser().getRoles(), key));

    @AfterEach void clear() { SecurityContextHolder.clearContext(); }

    @Test void exactRolesDoNotInheritAdminPrivilege() {
        assertFalse(security.hasRole("doctor"));
        assertFalse(security.hasRole("admin"));
        role("doctor"); assertTrue(security.hasRole("doctor")); assertFalse(security.hasRole("admin"));
        role("patient"); assertFalse(security.hasRole("doctor")); assertFalse(security.hasRole("admin"));
        role("admin"); assertFalse(security.hasRole("doctor")); assertTrue(security.hasRole("admin"));
        role("doctor", "1"); assertFalse(security.hasRole("doctor"));
    }

    @Test void dbAccountDisableDeleteOrMissingDeniesOldTokenDespiteCachedDoctorRole() {
        loginWithCachedRoles(900002L, roleObj("doctor", "0"));
        when(roleMapper.selectRolePermissionByUserId(900002L)).thenReturn(Collections.singletonList(roleObj("doctor", "0")));

        when(userMapper.selectUserById(900002L)).thenReturn(user(900002L, "0", "0"));
        assertTrue(dbSecurity.hasRole("doctor"));

        // Cached principal still says status=0 and role status=0; only DB changed.
        when(userMapper.selectUserById(900002L)).thenReturn(user(900002L, "1", "0"));
        assertFalse(dbSecurity.hasRole("doctor"), "disabled account must be denied on next check");

        when(userMapper.selectUserById(900002L)).thenReturn(user(900002L, "0", "2"));
        assertFalse(dbSecurity.hasRole("doctor"), "logically deleted account must be denied");

        when(userMapper.selectUserById(900002L)).thenReturn(null);
        assertFalse(dbSecurity.hasRole("doctor"), "missing account must be denied");
        verify(roleMapper, times(1)).selectRolePermissionByUserId(900002L);
    }

    @Test void dbRoleRemovalOrDisableDeniesOldTokenDespiteCachedDoctorRole() {
        loginWithCachedRoles(900002L, roleObj("doctor", "0"));
        when(userMapper.selectUserById(900002L)).thenReturn(user(900002L, "0", "0"));

        when(roleMapper.selectRolePermissionByUserId(900002L)).thenReturn(Collections.singletonList(roleObj("doctor", "0")));
        assertTrue(dbSecurity.hasRole("doctor"));

        // sys_user_role row removed (role assignment cancelled).
        when(roleMapper.selectRolePermissionByUserId(900002L)).thenReturn(Collections.emptyList());
        assertFalse(dbSecurity.hasRole("doctor"), "removed role assignment must revoke cached token role");

        // sys_role.status set to disabled.
        when(roleMapper.selectRolePermissionByUserId(900002L)).thenReturn(Collections.singletonList(roleObj("doctor", "1")));
        assertFalse(dbSecurity.hasRole("doctor"), "disabled role must revoke cached token role");

        when(roleMapper.selectRolePermissionByUserId(900002L)).thenReturn(Collections.singletonList(roleObj("patient", "0")));
        assertFalse(dbSecurity.hasRole("doctor"));
    }

    @Test void dbRoleSourceReplacesCachedRoleListInsteadOfUnioningIt() {
        loginWithCachedRoles(900002L, roleObj("patient", "0"));
        when(userMapper.selectUserById(900002L)).thenReturn(user(900002L, "0", "0"));
        when(roleMapper.selectRolePermissionByUserId(900002L)).thenReturn(Collections.singletonList(roleObj("doctor", "0")));
        assertTrue(dbSecurity.hasRole("doctor"), "newly granted DB role must not depend on stale cache");
        assertFalse(dbSecurity.hasRole("patient"), "cached role absent from DB must not be trusted");
    }

    @Test void liveCheckFailsClosedWithoutUserIdOrWhenMappersThrow() {
        loginWithCachedRoles(null, roleObj("doctor", "0"));
        assertFalse(dbSecurity.hasRole("doctor"));
        verifyNoInteractions(userMapper, roleMapper);

        loginWithCachedRoles(900002L, roleObj("doctor", "0"));
        when(userMapper.selectUserById(900002L)).thenThrow(new RuntimeException("db error with sensitive SQL"));
        assertFalse(dbSecurity.hasRole("doctor"));

        doReturn(user(900002L, "0", "0")).when(userMapper).selectUserById(900002L);
        doThrow(new RuntimeException("db role error")).when(roleMapper).selectRolePermissionByUserId(900002L);
        assertFalse(dbSecurity.hasRole("doctor"));
    }

    private void role(String key) { role(key, "0"); }
    private void role(String key, String status) {
        SysUser user = new SysUser(); user.setRoles(Collections.singletonList(roleObj(key, status)));
        LoginUser login = new LoginUser(user, Collections.emptySet());
        SecurityContextHolder.getContext().setAuthentication(
            new UsernamePasswordAuthenticationToken(login, null, Collections.emptyList()));
    }
    private static void loginWithCachedRoles(Long userId, SysRole... roles) {
        SysUser cached = user(userId, "0", "0");
        cached.setRoles(Arrays.asList(roles));
        LoginUser login = new LoginUser(userId, null, cached, Collections.emptySet());
        SecurityContextHolder.getContext().setAuthentication(
            new UsernamePasswordAuthenticationToken(login, null, Collections.emptyList()));
    }
    private static SysUser user(Long id, String status, String delFlag) {
        SysUser u = new SysUser(); u.setUserId(id); u.setStatus(status); u.setDelFlag(delFlag); return u;
    }
    private static SysRole roleObj(String key, String status) {
        SysRole r = new SysRole(); r.setRoleKey(key); r.setStatus(status); return r;
    }
}
