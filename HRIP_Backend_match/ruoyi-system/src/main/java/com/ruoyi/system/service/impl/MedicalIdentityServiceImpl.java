package com.ruoyi.system.service.impl;

import java.math.BigInteger;
import java.util.Date;
import java.util.List;

import javax.annotation.Resource;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ruoyi.common.core.domain.entity.SysRole;
import com.ruoyi.common.core.domain.entity.SysUser;
import com.ruoyi.common.constant.HttpStatus;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.utils.SecurityUtils;
import com.ruoyi.common.utils.StringUtils;
import com.ruoyi.system.domain.Info;
import com.ruoyi.system.domain.MedicalUserProfile;
import com.ruoyi.system.mapper.MedicalUserProfileMapper;
import com.ruoyi.system.mapper.SysRoleMapper;
import com.ruoyi.system.mapper.SysUserMapper;
import com.ruoyi.system.mapper.SysUserRoleMapper;
import com.ruoyi.system.service.IMedicalIdentityService;
import com.ruoyi.system.service.ISysRoleService;
import com.ruoyi.system.service.MedicalAccessPolicy;

/**
 * 医疗身份服务实现。
 *
 * <p>这里是「认证主体」与「医疗身份」之间唯一的桥：
 * 登录成功后由控制器调用 {@link #bindAccount(Info)} 得到档案，
 * 之后所有业务接口一律通过 {@link #currentProfile()} 取身份，
 * 不再接受前端传入的 userId。
 */
@Service
public class MedicalIdentityServiceImpl implements IMedicalIdentityService {

    private static final Logger log = LoggerFactory.getLogger(MedicalIdentityServiceImpl.class);

    /** 医疗角色对应的 RuoYi 角色 key 前缀，与 sql/upgrade_t1_identity.sql 保持一致 */
    private static final String ROLE_KEY_PATIENT = "patient";
    private static final String ROLE_KEY_DOCTOR = "doctor";
    private static final String ROLE_KEY_ADMIN = "admin";
    /** 角色表缺省时的兜底角色，避免完全没有角色导致登录不可用 */
    private static final String ROLE_KEY_FALLBACK = "common";

    @Resource
    private MedicalUserProfileMapper profileMapper;
    @Resource
    private SysUserMapper sysUserMapper;
    @Resource
    private SysUserRoleMapper sysUserRoleMapper;
    @Resource
    private SysRoleMapper roleMapper;
    @Resource
    private ISysRoleService roleService;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public MedicalUserProfile bindAccount(Info account) {
        if (account == null || account.getId() == null) {
            throw new ServiceException("医疗账号不存在，无法绑定身份", HttpStatus.UNAUTHORIZED);
        }
        MedicalUserProfile existing = profileMapper.selectByInfoId(account.getId());
        if (existing != null) {
            // 姓名可能被更正，但归属仍以 info_id 为准；只在姓名变化时同步快照
            if (StringUtils.isNotEmpty(account.getName())
                    && !account.getName().equals(existing.getRealName())) {
                existing.setRealName(account.getName());
                profileMapper.updateProfile(existing);
            }
            // 档案存在不代表角色已授权（历史数据、初始化脚本缺失、插入曾失败都可能造成缺角色），
            // 每次登录都做一次幂等补齐，否则 @PreAuthorize 会一直 403
            ensureRoleGranted(existing.getSysUserId(), existing.getMedicalRole());
            return existing;
        }

        String medicalRole = roleOfUserType(account.getUserType());
        SysUser sysUser = findOrCreateSysUser(account, medicalRole);
        ensureRoleGranted(sysUser.getUserId(), medicalRole);

        MedicalUserProfile profile = new MedicalUserProfile();
        profile.setSysUserId(sysUser.getUserId());
        profile.setInfoId(account.getId());
        profile.setMedicalRole(medicalRole);
        profile.setChainUserId(account.getId());
        profile.setRealName(StringUtils.isNotEmpty(account.getName()) ? account.getName() : sysUser.getNickName());
        profile.setStatus("0");
        profileMapper.insertProfile(profile);
        log.info("绑定医疗身份: sysUserId={}, infoId={}, role={}", sysUser.getUserId(), account.getId(), medicalRole);
        return profile;
    }

    @Override
    public MedicalUserProfile currentProfile() {
        Long sysUserId = SecurityUtils.getUserId();
        MedicalUserProfile profile = profileMapper.selectBySysUserId(sysUserId);
        if (profile == null) {
            throw new ServiceException("当前账号未绑定医疗身份，请重新登录", HttpStatus.FORBIDDEN);
        }
        if ("1".equals(profile.getStatus())) {
            throw new ServiceException("医疗身份已停用", HttpStatus.FORBIDDEN);
        }
        return profile;
    }

    @Override
    public Long currentInfoId() {
        return currentProfile().getInfoId();
    }

    @Override
    public String currentMedicalRole() {
        return currentProfile().getMedicalRole();
    }

    @Override
    public String currentRealName() {
        return currentProfile().getRealName();
    }

    @Override
    public SysUser loadSysUser(Long sysUserId) {
        SysUser user = sysUserMapper.selectUserById(sysUserId);
        if (user == null) {
            throw new ServiceException("认证主体不存在", HttpStatus.UNAUTHORIZED);
        }
        // 登录阶段还没有认证上下文，不能用带 @DataScope 的 roleService（会因取不到当前用户而抛异常）；
        // 这里只取该用户自己的角色，与认证后 user.getRoles() 的语义一致
        List<SysRole> roles = roleMapper.selectRolePermissionByUserId(sysUserId);
        user.setRoles(roles);
        return user;
    }

    @Override
    public boolean isAdmin() {
        return MedicalAccessPolicy.ROLE_ADMIN.equals(currentProfile().getMedicalRole());
    }

    @Override
    public boolean isDoctor() {
        return MedicalAccessPolicy.ROLE_DOCTOR.equals(currentProfile().getMedicalRole());
    }

    @Override
    public boolean isPatient() {
        return MedicalAccessPolicy.ROLE_PATIENT.equals(currentProfile().getMedicalRole());
    }

    /** userType：1 患者 2 医生 3 管理员（与历史 info.user_type 约定一致） */
    private String roleOfUserType(BigInteger userType) {
        if (userType == null) {
            return ROLE_KEY_PATIENT;
        }
        int type = userType.intValue();
        if (type == 2) {
            return ROLE_KEY_DOCTOR;
        }
        if (type == 3) {
            return ROLE_KEY_ADMIN;
        }
        return ROLE_KEY_PATIENT;
    }

    private SysUser findOrCreateSysUser(Info account, String medicalRole) {
        String loginName = StringUtils.isNotEmpty(account.getEmail())
                ? account.getEmail()
                : "med_" + account.getId();
        SysUser sysUser = sysUserMapper.selectUserByUserName(loginName);
        if (sysUser != null) {
            return sysUser;
        }
        sysUser = new SysUser();
        sysUser.setUserName(loginName);
        sysUser.setNickName(StringUtils.isNotEmpty(account.getName()) ? account.getName() : loginName);
        sysUser.setEmail(account.getEmail());
        // info 表已是 BCrypt；此处原样沿用，禁止二次加密
        sysUser.setPassword(account.getPassword());
        sysUser.setSex(genderToSex(account.getGender()));
        sysUser.setStatus("0");
        sysUser.setDelFlag("0");
        sysUser.setCreateBy("system");
        sysUser.setCreateTime(new Date());
        sysUser.setRemark("由医疗账号 " + account.getId() + " 自动绑定，角色 " + medicalRole);
        sysUserMapper.insertUser(sysUser);
        return sysUser;
    }

    private void ensureRoleGranted(Long sysUserId, String medicalRole) {
        Long roleId = findRoleId(medicalRole);
        if (roleId == null) {
            roleId = findRoleId(ROLE_KEY_FALLBACK);
        }
        if (roleId == null) {
            throw new ServiceException("角色未初始化，请先执行 sql/upgrade_t1_identity.sql");
        }
        // 先查后插：显式判断是否已授权，避免用「捕获一切异常」把真正的 SQL 故障当成幂等成功
        List<SysRole> granted = roleMapper.selectRolePermissionByUserId(sysUserId);
        if (granted != null) {
            for (SysRole role : granted) {
                if (roleId.equals(role.getRoleId())) {
                    log.debug("角色已存在，跳过重复授权: sysUserId={}, roleId={}", sysUserId, roleId);
                    return;
                }
            }
        }
        sysUserRoleMapper.insertUserRole(sysUserId, roleId);
    }

    private Long findRoleId(String roleKey) {
        // 同上：登录绑定阶段没有认证上下文，@DataScope 切面会抛异常，这里直接查角色表
        List<SysRole> roles = roleMapper.selectRoleAll();
        if (roles == null || roles.isEmpty()) {
            return null;
        }
        for (SysRole role : roles) {
            if (roleKey.equals(role.getRoleKey()) && "0".equals(role.getStatus())) {
                return role.getRoleId();
            }
        }
        return null;
    }

    private String genderToSex(String gender) {
        if ("男".equals(gender)) {
            return "0";
        }
        if ("女".equals(gender)) {
            return "1";
        }
        return "2";
    }
}
