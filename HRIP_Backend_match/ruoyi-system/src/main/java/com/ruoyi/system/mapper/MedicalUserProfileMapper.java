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

    /** 新增档案 */
    int insertProfile(MedicalUserProfile profile);

    /** 更新档案（姓名/角色/状态/签名密钥等可变字段） */
    int updateProfile(MedicalUserProfile profile);

    /** 单次更新链上绑定信息 */
    int updateChainBinding(@Param("sysUserId") Long sysUserId,
                           @Param("chainUserId") Long chainUserId,
                           @Param("chainAddress") String chainAddress);

    /** 统计某医疗角色的档案数（用于演示/运维核对） */
    int countByMedicalRole(String medicalRole);
}
