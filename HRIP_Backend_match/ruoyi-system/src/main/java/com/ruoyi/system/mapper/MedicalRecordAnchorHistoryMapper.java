package com.ruoyi.system.mapper;

import com.ruoyi.system.domain.MedicalRecordAnchorHistory;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * 历史锚定留痕 Mapper（T02）。
 */
public interface MedicalRecordAnchorHistoryMapper {
    int insertHistory(MedicalRecordAnchorHistory record);

    List<MedicalRecordAnchorHistory> selectByRecordAndVersion(@Param("recordId") Long recordId,
                                                              @Param("versionNo") Integer versionNo);
}
