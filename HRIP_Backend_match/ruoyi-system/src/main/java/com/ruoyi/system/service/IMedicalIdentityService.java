package com.ruoyi.system.service;

import com.ruoyi.common.core.domain.entity.SysUser;
import com.ruoyi.system.domain.Info;
import com.ruoyi.system.domain.MedicalUserProfile;

/**
 * 医疗身份服务：认证主体（sys_user）与医疗身份（info / 链上账户）的唯一绑定入口。
 */
public interface IMedicalIdentityService {

    /**
     * 把医疗账号绑定到认证主体；已绑定则直接返回既有档案（幂等）。
     * 首次调用会创建 sys_user 与 sys_role 关联。
     */
    MedicalUserProfile bindAccount(Info account);

    /** 当前登录者的医疗档案；未认证抛 401，未绑定抛 403 */
    MedicalUserProfile currentProfile();

    /** 当前登录者的医疗业务账号 ID（info.id） */
    Long currentInfoId();

    /** 当前登录者的医疗角色：patient / doctor / admin */
    String currentMedicalRole();

    /** 当前登录者的真实姓名快照 */
    String currentRealName();

    /** 按认证主体加载带角色集合的 SysUser（用于签发 token 及 @PreAuthorize 判定） */
    SysUser loadSysUser(Long sysUserId);

    boolean isAdmin();

    boolean isDoctor();

    boolean isPatient();
}
