package com.ruoyi.system.service.impl;

import java.util.ArrayList;
import java.util.List;

import javax.annotation.Resource;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.ruoyi.common.constant.HttpStatus;
import com.ruoyi.common.core.domain.entity.SysRole;
import com.ruoyi.common.core.domain.entity.SysUser;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.utils.SecurityUtils;
import com.ruoyi.common.utils.StringUtils;
import com.ruoyi.system.domain.MedicalActor;
import com.ruoyi.system.domain.MedicalUserProfile;
import com.ruoyi.system.mapper.MedicalUserProfileMapper;
import com.ruoyi.system.mapper.SysRoleMapper;
import com.ruoyi.system.mapper.SysUserMapper;
import com.ruoyi.system.service.MedicalAccessPolicy;
import com.ruoyi.system.service.MedicalActorResolver;

/**
 * 身份缝实现：档案 → 执行者，全部校验在这里一次做完。
 *
 * <p>校验顺序（任一步失败即拒绝，错误信息按「对用户可读、对攻击者不泄露」取舍）：
 * <ol>
 *   <li>无认证上下文 → 401</li>
 *   <li>无医疗档案 → 403「当前账号未绑定医疗身份，请重新登录」</li>
 *   <li>档案不完整（info_id 空 / real_name 空 / 角色非 patient|doctor|admin）→ 403</li>
 *   <li>档案停用（status = 1）→ 403</li>
 *   <li>授权角色与医疗角色冲突（sys_role 里没有对应 role_key）→ 403</li>
 *   <li>医生未完成链上绑定（chain_user_id 为空）→ 403</li>
 * </ol>
 *
 * <p>注意：{@code chain_address} 现有数据普遍为空，<b>不能</b>拿它做门禁，否则所有医生都会被挡。
 */
@Service
public class MedicalActorResolverImpl implements MedicalActorResolver {

    private static final Logger log = LoggerFactory.getLogger(MedicalActorResolverImpl.class);

    private static final String STATUS_DISABLED = "1";

    @Resource
    private MedicalUserProfileMapper profileMapper;
    @Resource
    private SysUserMapper sysUserMapper;
    @Resource
    private SysRoleMapper roleMapper;

    @Override
    public MedicalActor current() {
        Long sysUserId;
        try {
            sysUserId = SecurityUtils.getUserId();
        } catch (ServiceException e) {
            throw new ServiceException("未认证或登录已失效，请重新登录", HttpStatus.UNAUTHORIZED);
        }
        return resolve(sysUserId);
    }

    @Override
    public MedicalActor resolve(Long sysUserId) {
        if (sysUserId == null) {
            throw new ServiceException("未认证或登录已失效，请重新登录", HttpStatus.UNAUTHORIZED);
        }
        MedicalUserProfile profile = profileMapper.selectBySysUserId(sysUserId);
        if (profile == null) {
            throw new ServiceException("当前账号未绑定医疗身份，请重新登录", HttpStatus.FORBIDDEN);
        }
        if (profile.getInfoId() == null
                || StringUtils.isEmpty(profile.getRealName())
                || !MedicalAccessPolicy.isKnownRole(profile.getMedicalRole())) {
            throw new ServiceException("医疗身份档案不完整，请联系管理员", HttpStatus.FORBIDDEN);
        }
        if (STATUS_DISABLED.equals(profile.getStatus())) {
            throw new ServiceException("医疗身份已停用", HttpStatus.FORBIDDEN);
        }

        SysUser sysUser = sysUserMapper.selectUserById(sysUserId);
        if (sysUser == null) {
            throw new ServiceException("医疗身份档案与认证主体不一致，请联系管理员", HttpStatus.FORBIDDEN);
        }

        List<String> roleKeys = loadRoleKeys(sysUserId);
        if (!roleKeys.contains(profile.getMedicalRole())) {
            log.warn("医疗角色与授权角色冲突: sysUserId={}, medicalRole={}, roleKeys={}",
                    sysUserId, profile.getMedicalRole(), roleKeys);
            throw new ServiceException("医疗身份角色与授权角色冲突，请联系管理员", HttpStatus.FORBIDDEN);
        }
        if (MedicalAccessPolicy.ROLE_DOCTOR.equals(profile.getMedicalRole())
                && profile.getChainUserId() == null) {
            throw new ServiceException("医疗身份未完成链上绑定，请联系管理员", HttpStatus.FORBIDDEN);
        }

        MedicalActor actor = MedicalActor.of(profile);
        actor.setUsername(sysUser.getUserName());
        actor.setDeptId(sysUser.getDeptId());
        actor.setRoleKeys(roleKeys);
        return actor;
    }

    @Override
    public Long resolveSysUserIdByLegacyLoginName(String legacyLoginName) {
        if (StringUtils.isEmpty(legacyLoginName)) {
            return null;
        }
        String alias = legacyLoginName.trim();
        if (alias.isEmpty()) {
            return null;
        }
        MedicalUserProfile profile = profileMapper.selectByLegacyLoginName(alias);
        if (profile == null || profile.getSysUserId() == null) {
            return null;
        }
        if (STATUS_DISABLED.equals(profile.getStatus())) {
            log.info("历史登录名命中的医疗身份已停用，拒绝登录: sysUserId={}", profile.getSysUserId());
            return null;
        }
        return profile.getSysUserId();
    }

    private List<String> loadRoleKeys(Long sysUserId) {
        List<SysRole> roles = roleMapper.selectRolePermissionByUserId(sysUserId);
        List<String> keys = new ArrayList<>();
        if (roles != null) {
            for (SysRole role : roles) {
                if (role != null && StringUtils.isNotEmpty(role.getRoleKey())) {
                    keys.add(role.getRoleKey());
                }
            }
        }
        return keys;
    }
}
