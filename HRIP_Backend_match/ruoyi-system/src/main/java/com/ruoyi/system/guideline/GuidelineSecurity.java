package com.ruoyi.system.guideline;

import com.ruoyi.common.core.domain.entity.SysRole;
import com.ruoyi.common.core.domain.model.LoginUser;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

@Component("guidelineSecurity")
public class GuidelineSecurity {
    public boolean hasRole(String role) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || !(auth.getPrincipal() instanceof LoginUser)) return false;
        LoginUser login = (LoginUser) auth.getPrincipal();
        if (login.getUser() == null || login.getUser().getRoles() == null) return false;
        for (SysRole assigned : login.getUser().getRoles()) {
            if (assigned != null && "0".equals(assigned.getStatus()) && role != null && role.equals(assigned.getRoleKey())) return true;
        }
        return false;
    }
}
