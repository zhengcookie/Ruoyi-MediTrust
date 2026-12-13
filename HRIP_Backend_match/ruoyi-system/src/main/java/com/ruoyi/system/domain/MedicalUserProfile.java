package com.ruoyi.system.domain;

import java.io.Serializable;
import java.util.Date;

/**
 * 医疗身份档案：认证主体（sys_user）与医疗/链上身份的绑定关系。
 *
 * <p>这是 T1「身份地基」的核心表：认证只认 sys_user，业务归属只认本表的 info_id / real_name，
 * 服务端不得再相信请求里携带的 userId。
 */
public class MedicalUserProfile implements Serializable {

    private static final long serialVersionUID = 1L;

    /** 认证主体 sys_user.user_id */
    private Long sysUserId;
    /** 医疗业务账号 info.id（当前与链上 userId 同源） */
    private Long infoId;
    /** 医疗角色：patient / doctor / admin */
    private String medicalRole;
    /** 链上用户 ID */
    private Long chainUserId;
    /** 链上账户地址 */
    private String chainAddress;
    /** 链上身份名（issue #61：info.name 的受控快照，仅供链上身份核对与展示，<b>不参与认证与授权</b>） */
    private String chainIdentityName;
    /**
     * 历史医疗登录名（issue #61）：{@code info.name} 受控回填得到的唯一别名。
     *
     * <p>只在认证阶段用来定位 sys_user（旧前端仍按姓名登录），授权一律走 sys_user_id；
     * 重名或多义时该字段为 null（由迁移脚本的唯一性判据保证），登录直接按凭据错误处理。
     */
    private String legacyLoginName;
    /** 真实姓名快照 */
    private String realName;
    /** 状态：0 正常 1 停用 */
    private String status;
    /** 医生签名公钥（T3） */
    private String signPubKey;
    /** 医生签名私钥密文（T3） */
    private String signPrivKeyCipher;
    private Date createTime;
    private Date updateTime;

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

    public String getChainIdentityName() {
        return chainIdentityName;
    }

    public void setChainIdentityName(String chainIdentityName) {
        this.chainIdentityName = chainIdentityName;
    }

    public String getLegacyLoginName() {
        return legacyLoginName;
    }

    public void setLegacyLoginName(String legacyLoginName) {
        this.legacyLoginName = legacyLoginName;
    }

    public String getRealName() {
        return realName;
    }

    public void setRealName(String realName) {
        this.realName = realName;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getSignPubKey() {
        return signPubKey;
    }

    public void setSignPubKey(String signPubKey) {
        this.signPubKey = signPubKey;
    }

    public String getSignPrivKeyCipher() {
        return signPrivKeyCipher;
    }

    public void setSignPrivKeyCipher(String signPrivKeyCipher) {
        this.signPrivKeyCipher = signPrivKeyCipher;
    }

    public Date getCreateTime() {
        return createTime;
    }

    public void setCreateTime(Date createTime) {
        this.createTime = createTime;
    }

    public Date getUpdateTime() {
        return updateTime;
    }

    public void setUpdateTime(Date updateTime) {
        this.updateTime = updateTime;
    }
}
