package com.ruoyi.system.guideline;

import static org.junit.jupiter.api.Assertions.*;
import java.util.Collections;
import com.ruoyi.common.core.domain.entity.SysRole;
import com.ruoyi.common.core.domain.entity.SysUser;
import com.ruoyi.common.core.domain.model.LoginUser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

class GuidelineSecurityTest {
    private final GuidelineSecurity security = new GuidelineSecurity();

    @AfterEach void clear() { SecurityContextHolder.clearContext(); }

    @Test void exactRolesDoNotInheritAdminPrivilege() {
        assertFalse(security.hasRole("doctor"));
        assertFalse(security.hasRole("admin"));
        role("doctor"); assertTrue(security.hasRole("doctor")); assertFalse(security.hasRole("admin"));
        role("patient"); assertFalse(security.hasRole("doctor")); assertFalse(security.hasRole("admin"));
        role("admin"); assertFalse(security.hasRole("doctor")); assertTrue(security.hasRole("admin"));
        role("doctor", "1"); assertFalse(security.hasRole("doctor"));
    }

    private void role(String key) {
        role(key, "0");
    }
    private void role(String key, String status) {
        SysRole role = new SysRole(); role.setRoleKey(key); role.setStatus(status);
        SysUser user = new SysUser(); user.setRoles(Collections.singletonList(role));
        LoginUser login = new LoginUser(user, Collections.emptySet());
        SecurityContextHolder.getContext().setAuthentication(
            new UsernamePasswordAuthenticationToken(login, null, Collections.emptyList()));
    }
}
