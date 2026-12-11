package com.ruoyi.system.mapper;

import com.ruoyi.system.domain.MedicalRecordEvidence;
import org.apache.ibatis.annotations.Param;

public interface MedicalRecordEvidenceMapper {
    MedicalRecordEvidence selectByRecordAndVersion(@Param("recordId") Long recordId,
                                                   @Param("versionNo") Integer versionNo);

    int insertEvidence(MedicalRecordEvidence evidence);

    int updateEvidence(MedicalRecordEvidence evidence);
}
