package com.ruoyi.system.mapper;

import java.util.List;
import com.ruoyi.system.domain.MedicalRecordAuthorization;

/** 病历显式授权 数据层（T2） */
public interface MedicalRecordAuthorizationMapper {

    /** 当前生效的授权（ACTIVE 且未过期） */
    MedicalRecordAuthorization selectActive(@org.apache.ibatis.annotations.Param("recordId") Long recordId,
                                            @org.apache.ibatis.annotations.Param("doctorId") Long doctorId);

    List<MedicalRecordAuthorization> selectByRecord(Long recordId);

    /** 该医生被授权可查看的病历 ID（用于病历列表合并） */
    List<Long> selectAuthorizedRecordIds(Long doctorId);

    int insertAuthorization(MedicalRecordAuthorization authorization);

    int updateAuthorization(MedicalRecordAuthorization authorization);

    int revoke(@org.apache.ibatis.annotations.Param("recordId") Long recordId,
               @org.apache.ibatis.annotations.Param("doctorId") Long doctorId);
}
