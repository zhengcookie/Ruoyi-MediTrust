package com.ruoyi.framework.web.service;

import com.alibaba.fastjson2.JSONObject;
import com.ruoyi.common.constant.HttpStatus;
import com.ruoyi.common.core.domain.entity.SysUser;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.exception.base.BaseException;
import com.ruoyi.common.utils.StringUtils;
import com.ruoyi.system.domain.MedicalUserProfile;
import com.ruoyi.system.mapper.MedicalUserProfileMapper;
import com.ruoyi.system.mapper.SysUserMapper;
import com.ruoyi.system.service.MedicalActorResolver;
import com.ruoyi.system.service.MedicalAuditService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import javax.annotation.Resource;
import java.math.BigInteger;
import java.util.Set;

/**
 * 医疗登录薄适配器（issue #61）。
 *
 * <p>职责只有一个：把「医疗登录页提交的标识」映射到 <b>sys_user</b>，然后交给 RuoYi 认证链
 * （{@link SysLoginService#login(String, String, String, String)}，含图形验证码、IP 黑名单、
 * 密码重试锁定）完成真正的身份认证，最后把 identity 声明以显式字段返回。
 *
 * <p>关键约束：
 * <ul>
 *   <li>登录标识只允许两种来源：<b>sys_user.user_name</b>（权威），或
 *       medical_user_profile.legacy_login_name（受控回填的唯一别名，仅用于定位 sys_user）。</li>
 *   <li>绝不返回、也绝不接受「授权用 userId」。返回的 sysUserId 是<b>已认证主体</b>的标识，
 *       仅用于前端做展示与本地缓存；任何后端判权都从 token 重新解析（见 MedicalActorResolver）。</li>
 *   <li>认证通过但缺少/停用/角色冲突的医疗档案一律 fail-closed，不给半成品登录态。</li>
 * </ul>
 */
@Service
public class MedicalLoginService {

    private static final Logger log = LoggerFactory.getLogger(MedicalLoginService.class);

    private static final int CODE_OK = 200;
    private static final int CODE_BAD_REQUEST = 400;
    private static final int CODE_UNAUTHORIZED = 401;
    private static final int CODE_FORBIDDEN = 403;
    private static final String ROLE_PATIENT = "patient";
    private static final String ROLE_DOCTOR = "doctor";
    private static final String ROLE_ADMIN = "admin";

    @Resource
    private SysLoginService sysLoginService;
    @Resource
    private SysUserMapper sysUserMapper;
    @Resource
    private MedicalUserProfileMapper profileMapper;
    @Resource
    private MedicalActorResolver actorResolver;
    @Resource
    private SysPermissionService permissionService;
    @Resource
    private MedicalAuditService auditService;

    /**
     * 医疗登录。
     *
     * @param userName 医疗登录标识（sys_user.user_name 或 legacy_login_name）
     * @param userType 前端选择的身份：1 患者 / 2 医生 / 3 管理员（仅做一致性校验，不作为判权依据）
     * @param password 明文密码（交给 Spring Security 的 PasswordEncoder 比对）
     * @param code     图形验证码（sys.account.captchaEnabled=true 时必填）
     * @param uuid     图形验证码 uuid
     */
    public JSONObject login(String userName, BigInteger userType, String password, String code, String uuid) {
        if (StringUtils.isBlank(userName) || StringUtils.isBlank(password)) {
            return fail(CODE_UNAUTHORIZED, "用户名或密码错误");
        }
        SysUser target = resolveSubject(userName);
        if (target == null) {
            // 不区分「不存在」与「密码错误」，避免探测账号是否存在
            auditService.login(userName, roleOfUserType(userType), false);
            return fail(CODE_UNAUTHORIZED, "用户名或密码错误");
        }

        String token;
        try {
            token = sysLoginService.login(target.getUserName(), password, code, uuid);
        } catch (ServiceException e) {
            auditService.login(userName, roleOfUserType(userType), false);
            Integer errCode = e.getCode();
            return fail(errCode == null || errCode == 0 ? CODE_BAD_REQUEST : errCode, safeMessage(e));
        } catch (BaseException e) {
            // 验证码错误/过期、密码错误、账号锁定等用户级异常：消息来自 i18n 资源，可直接回给前端
            auditService.login(userName, roleOfUserType(userType), false);
            return fail(CODE_BAD_REQUEST, safeMessage(e));
        } catch (Exception e) {
            log.warn("医疗登录认证失败: loginName={}", userName, e);
            auditService.login(userName, roleOfUserType(userType), false);
            return fail(CODE_UNAUTHORIZED, "用户名或密码错误");
        }

        MedicalUserProfile profile = profileMapper.selectBySysUserId(target.getUserId());
        if (profile == null) {
            auditService.login(userName, roleOfUserType(userType), false);
            return fail(CODE_FORBIDDEN, "该账号未绑定医疗身份，请联系管理员");
        }
        if ("1".equals(profile.getStatus())) {
            auditService.login(userName, profile.getMedicalRole(), false);
            return fail(CODE_FORBIDDEN, "医疗身份已停用，请联系管理员");
        }
        Set<String> roleKeys = permissionService.getRolePermission(target);
        if (roleKeys == null || !roleKeys.contains(profile.getMedicalRole())) {
            auditService.login(userName, profile.getMedicalRole(), false);
            return fail(CODE_FORBIDDEN, "医疗身份角色与授权角色冲突，请联系管理员");
        }
        if (userType != null && !roleOfUserType(userType).equals(profile.getMedicalRole())) {
            auditService.login(userName, profile.getMedicalRole(), false);
            return fail(CODE_FORBIDDEN, "所选身份与该账号不一致，请重新选择");
        }

        auditService.login(userName, profile.getMedicalRole(), true);
        JSONObject out = new JSONObject();
        out.put("code", CODE_OK);
        out.put("msg", "登录成功");
        out.put("token", token);
        out.put("sysUserId", target.getUserId());
        out.put("username", target.getUserName());
        out.put("roles", roleKeys);
        out.put("profileId", profile.getSysUserId());
        out.put("medicalUserType", profile.getMedicalRole());
        // 兼容旧前端：medicalRole 是无歧义的只读展示字段，不参与任何判权
        out.put("medicalRole", profile.getMedicalRole());
        out.put("displayName", StringUtils.isNotEmpty(profile.getRealName())
                ? profile.getRealName() : target.getNickName());
        // 兼容字段：旧前端把它当「本地展示/比对用的医疗档案编号」（如判断病历是否本人主治）。
        // 它不是认证主体标识，后端任何判权都不读取它，也不接受它作为入参可信来源。
        out.put("legacyMedicalUserId", profile.getInfoId());
        return out;
    }

    /**
     * 定位认证主体：先按 sys_user.user_name（权威），再按 legacy_login_name（唯一的兼容别名）。
     * 两者都不命中则返回 null，由调用方给出统一的模糊错误。
     */
    private SysUser resolveSubject(String userName) {
        SysUser direct = sysUserMapper.selectUserByUserName(userName);
        if (direct != null) {
            return direct;
        }
        Long sysUserId = actorResolver.resolveSysUserIdByLegacyLoginName(userName);
        return sysUserId == null ? null : sysUserMapper.selectUserById(sysUserId);
    }

    /** userType：1 患者 2 医生 3 管理员；空值按患者处理（与历史约定一致） */
    private String roleOfUserType(BigInteger userType) {
        if (userType == null) {
            return ROLE_PATIENT;
        }
        int type = userType.intValue();
        if (type == 2) {
            return ROLE_DOCTOR;
        }
        if (type == 3) {
            return ROLE_ADMIN;
        }
        return ROLE_PATIENT;
    }

    private String safeMessage(Exception e) {
        return StringUtils.isNotEmpty(e.getMessage()) ? e.getMessage() : "登录失败，请稍后重试";
    }

    private JSONObject fail(int code, String msg) {
        JSONObject out = new JSONObject();
        out.put("code", code);
        out.put("msg", msg);
        return out;
    }
}
