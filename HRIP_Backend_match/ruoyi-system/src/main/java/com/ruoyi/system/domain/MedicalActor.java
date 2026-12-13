package com.ruoyi.system.domain;

import java.io.Serializable;
import java.util.Collections;
import java.util.List;

/**
 * 医疗执行者（Medical Actor）：一次请求里「当前登录者是谁、能代表谁」的完整快照。
 *
 * <p>issue #61 的缝就在这里：{@code sys_user} 是唯一认证主体，{@link MedicalUserProfile}
 * 是它的 1:1 扩展。业务代码不再各自去拼 {@code SecurityUtils.getUserId()} + 档案查询，
 * 而是统一经 {@code MedicalActorResolver} 拿到本对象；拿不到就 fail-closed，
 * 不允许退化成「按姓名猜一个身份」。
 *
 * <p>字段语义（不要混用）：
 * <ul>
 *   <li>{@code sysUserId} —— 认证主体，授权判定只用它（{@code *_sys_user_id} 列）</li>
 *   <li>{@code infoId} —— 医疗业务账号 / 链上 userId，仅用于 legacy info 域与链上调用</li>
 *   <li>{@code roleKeys} —— 该主体在 {@code sys_role} 里实际持有的角色 key（来自数据库，不信 token 载荷）</li>
 * </ul>
 */
public class MedicalActor implements Serializable {

    private static final long serialVersionUID = 1L;

    /** 医疗角色取值（与 MedicalAccessPolicy.ROLE_* 同源，policy 直接别名这里） */
    public static final String ROLE_PATIENT = "patient";
    public static final String ROLE_DOCTOR = "doctor";
    public static final String ROLE_ADMIN = "admin";

    /** 认证主体 sys_user.user_id（也是 {@code medical_user_profile} 的主键） */
    private Long sysUserId;
    /** 医疗业务账号 info.id / 链上 userId（legacy 域） */
    private Long infoId;
    /** 医疗角色：patient / doctor / admin */
    private String medicalRole;
    /** 真实姓名快照（来自档案 real_name） */
    private String realName;
    /** 链上用户 ID，未绑定时为 null */
    private Long chainUserId;
    /** 链上账户地址，未绑定时为 null（现有数据普遍为 null，不能拿它做门禁） */
    private String chainAddress;
    /** 档案状态：0 正常 1 停用 */
    private String status;
    /** 认证主体登录名（sys_user.user_name） */
    private String username;
    /** 认证主体所属部门（sys_user.dept_id） */
    private Long deptId;
    /** 认证主体实际持有的 sys_role.role_key */
    private List<String> roleKeys = Collections.emptyList();

    /** 由档案派生出最小可用执行者；用户名/部门/角色由解析器补齐 */
    public static MedicalActor of(MedicalUserProfile profile) {
        if (profile == null) {
            return null;
        }
        MedicalActor actor = new MedicalActor();
        actor.setSysUserId(profile.getSysUserId());
        actor.setInfoId(profile.getInfoId());
        actor.setMedicalRole(profile.getMedicalRole());
        actor.setRealName(profile.getRealName());
        actor.setChainUserId(profile.getChainUserId());
        actor.setChainAddress(profile.getChainAddress());
        actor.setStatus(profile.getStatus());
        return actor;
    }

    /** 展示名：优先真实姓名，其次登录名，最后退回 sysUserId，避免前端出现 "null" */
    public String getDisplayName() {
        if (realName != null && !realName.trim().isEmpty()) {
            return realName;
        }
        if (username != null && !username.trim().isEmpty()) {
            return username;
        }
        return sysUserId == null ? null : String.valueOf(sysUserId);
    }

    public boolean isAdmin() {
        return ROLE_ADMIN.equals(medicalRole);
    }

    public boolean isDoctor() {
        return ROLE_DOCTOR.equals(medicalRole);
    }

    public boolean isPatient() {
        return ROLE_PATIENT.equals(medicalRole);
    }

    /** 是否持有某个 RuoYi 角色 key；roleKeys 为空一律 false（不猜、不放行） */
    public boolean hasSysRole(String roleKey) {
        return roleKey != null && roleKeys != null && roleKeys.contains(roleKey);
    }

    public Long getSysUserId() {
        return sysUserId;
    }

    public void setSysUserId(Long sysUserId) {
        this.sysUserId = sysUserId;
    }

    public Long getInfoId() {
        return infoId;
    }

    public void setInfoId(Long infoId) {
        this.infoId = infoId;
    }

    public String getMedicalRole() {
        return medicalRole;
    }

    public void setMedicalRole(String medicalRole) {
        this.medicalRole = medicalRole;
    }

    public String getRealName() {
        return realName;
    }

    public void setRealName(String realName) {
        this.realName = realName;
    }

    public Long getChainUserId() {
        return chainUserId;
    }

    public void setChainUserId(Long chainUserId) {
        this.chainUserId = chainUserId;
    }

    public String getChainAddress() {
        return chainAddress;
    }

    public void setChainAddress(String chainAddress) {
        this.chainAddress = chainAddress;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username;
    }

    public Long getDeptId() {
        return deptId;
    }

    public void setDeptId(Long deptId) {
        this.deptId = deptId;
    }

    public List<String> getRoleKeys() {
        return roleKeys;
    }

    public void setRoleKeys(List<String> roleKeys) {
        this.roleKeys = roleKeys == null ? Collections.emptyList() : roleKeys;
    }

    @Override
    public String toString() {
        return "MedicalActor{sysUserId=" + sysUserId + ", infoId=" + infoId
                + ", role=" + medicalRole + ", username=" + username + "}";
    }
}
