package com.ruoyi.system.guideline;

import com.ruoyi.common.core.domain.entity.SysRole;
import com.ruoyi.common.core.domain.entity.SysUser;
import com.ruoyi.common.core.domain.model.LoginUser;
import com.ruoyi.system.mapper.SysRoleMapper;
import com.ruoyi.system.mapper.SysUserMapper;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

/**
 * 指南接口角色鉴权。生产环境每次按数据库当前用户与角色状态核验，
 * 不使用登录时缓存在 Redis 中的角色快照，确保账号停用/删除或医生角色取消后旧令牌立即失效。
 */
@Component("guidelineSecurity")
public class GuidelineSecurity {
    private static final Logger log = LoggerFactory.getLogger(GuidelineSecurity.class);

    /** 当前登录主体的实时角色核验来源。 */
    @FunctionalInterface
    public interface RoleVerifier {
        boolean hasCurrentRole(LoginUser login, String roleKey);
    }

    private final RoleVerifier roleVerifier;

    @Autowired
    public GuidelineSecurity(SysUserMapper userMapper, SysRoleMapper roleMapper) {
        this.roleVerifier = (login, roleKey) -> hasCurrentDatabaseRole(login, roleKey, userMapper, roleMapper);
    }

    public GuidelineSecurity(RoleVerifier roleVerifier) {
        this.roleVerifier = roleVerifier;
    }

    public boolean hasRole(String role) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || !(auth.getPrincipal() instanceof LoginUser)) return false;
        if (role == null) return false;
        LoginUser login = (LoginUser) auth.getPrincipal();
        if (login.getUser() == null) return false;
        try {
            return roleVerifier.hasCurrentRole(login, role);
        } catch (RuntimeException ex) {
            // Fail closed on account/role lookup errors without logging SQL details or tokens.
            log.warn("guideline role verification failed, denying access");
            return false;
        }
    }

    public static boolean hasEnabledRole(List<SysRole> roles, String roleKey) {
        if (roles == null || roleKey == null) return false;
        for (SysRole assigned : roles) {
            if (assigned != null && "0".equals(assigned.getStatus()) && roleKey.equals(assigned.getRoleKey())) return true;
        }
        return false;
    }

    private static boolean hasCurrentDatabaseRole(LoginUser login, String roleKey,
            SysUserMapper userMapper, SysRoleMapper roleMapper) {
        Long userId = login.getUserId() != null ? login.getUserId() : login.getUser().getUserId();
        if (userId == null) return false;
        SysUser user = userMapper.selectUserById(userId);
        if (user == null || !"0".equals(user.getStatus()) || !"0".equals(user.getDelFlag())) return false;
        return hasEnabledRole(roleMapper.selectRolePermissionByUserId(userId), roleKey);
    }
}
