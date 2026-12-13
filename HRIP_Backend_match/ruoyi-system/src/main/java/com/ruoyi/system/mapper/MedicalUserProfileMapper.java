package com.ruoyi.system.mapper;

import org.apache.ibatis.annotations.Param;
import com.ruoyi.system.domain.MedicalUserProfile;

/**
 * 医疗身份档案 数据层
 */
public interface MedicalUserProfileMapper {

    /** 按认证主体查询 */
    MedicalUserProfile selectBySysUserId(Long sysUserId);

    /** 按医疗业务账号查询 */
    MedicalUserProfile selectByInfoId(Long infoId);

    /**
     * 按历史医疗登录名查询（issue #61：仅认证阶段定位 sys_user 用）。
     *
     * <p>依赖 uk_med_profile_legacy_login 唯一索引；重名数据在迁移时已被丢弃，不会命中多行。
     */
    MedicalUserProfile selectByLegacyLoginName(@Param("legacyLoginName") String legacyLoginName);

    /** 新增档案 */
    int insertProfile(MedicalUserProfile profile);

    /** 更新档案（姓名/角色/状态/签名密钥等可变字段） */
    int updateProfile(MedicalUserProfile profile);

    /** 单次更新链上绑定信息 */
    int updateChainBinding(@Param("sysUserId") Long sysUserId,
                           @Param("chainUserId") Long chainUserId,
                           @Param("chainAddress") String chainAddress);

    /**
     * 该医生责任范围内患者的 legacy infoId 列表（去重）。
     *
     * <p>issue #61：归属按 appointments.*_sys_user_id 判定，
     * 返回 infoId 仅供仍停留在 legacy info 域的展示查询使用（info 表尚未迁移）。
     */
    java.util.List<Long> selectPatientInfoIdsByDoctorSysUserId(@Param("doctorSysUserId") Long doctorSysUserId);

    /** 统计某医疗角色的档案数（用于演示/运维核对） */
    int countByMedicalRole(String medicalRole);
}
