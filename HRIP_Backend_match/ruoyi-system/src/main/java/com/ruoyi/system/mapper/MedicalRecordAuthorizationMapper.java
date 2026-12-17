package com.ruoyi.system.mapper;

import java.util.List;
import com.ruoyi.system.domain.MedicalRecordAuthorization;

/** 病历显式授权 数据层（T2） */
public interface MedicalRecordAuthorizationMapper {

    /** 当前生效的授权（ACTIVE 且未过期）；doctorSysUserId 必须是 sys_user_id，不得传 info_id */
    MedicalRecordAuthorization selectActive(@org.apache.ibatis.annotations.Param("recordId") Long recordId,
                                            @org.apache.ibatis.annotations.Param("doctorSysUserId") Long doctorSysUserId);

    List<MedicalRecordAuthorization> selectByRecord(Long recordId);

    /** 该医生被授权可查看的病历 ID（用于病历列表合并）；doctorSysUserId 是 sys_user_id */
    List<Long> selectAuthorizedRecordIds(Long doctorSysUserId);

    /**
     * 该医生历史上/当前有关联授权（ACTIVE、REVOKED、EXPIRED 全包含）的病历 ID。
     * 用于医生端审计可见范围：被撤销后仍应看到自己相关病历的授权变更记录。
     */
    List<Long> selectRecordIdsByDoctorSysUserId(Long doctorSysUserId);

    int insertAuthorization(MedicalRecordAuthorization authorization);

    int updateAuthorization(MedicalRecordAuthorization authorization);

    /** 撤销授权；doctorSysUserId 是 sys_user_id，不是 info_id */
    int revoke(@org.apache.ibatis.annotations.Param("recordId") Long recordId,
               @org.apache.ibatis.annotations.Param("doctorSysUserId") Long doctorSysUserId);
}
