package com.ruoyi.system.mapper;

import java.util.List;
import com.ruoyi.system.domain.MedicalRecordVersion;

/** 病历版本快照 数据层（T2） */
public interface MedicalRecordVersionMapper {
    int insertVersion(MedicalRecordVersion version);
    MedicalRecordVersion selectByRecordAndVersion(@org.apache.ibatis.annotations.Param("recordId") Long recordId,
                                                  @org.apache.ibatis.annotations.Param("versionNo") Integer versionNo);
    List<MedicalRecordVersion> selectByRecord(Long recordId);
    Integer selectMaxVersionNo(Long recordId);
}
