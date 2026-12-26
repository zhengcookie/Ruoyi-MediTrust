package com.ruoyi.system.mapper;

import com.ruoyi.system.domain.MedicalRecordEvidence;
import org.apache.ibatis.annotations.Param;

public interface MedicalRecordEvidenceMapper {
    MedicalRecordEvidence selectByRecordAndVersion(@Param("recordId") Long recordId,
                                                   @Param("versionNo") Integer versionNo);

    MedicalRecordEvidence selectById(@Param("id") Long id);

    int insertEvidence(MedicalRecordEvidence evidence);

    int updateEvidence(MedicalRecordEvidence evidence);

    /** #126 对账扫描：只返回 PENDING 行，按到期时间与 id 稳定排序。 */
    java.util.List<MedicalRecordEvidence> selectPendingForReconcile(@Param("limit") int limit);

    /** 按存证状态计数（T9 运营汇总，聚合查询不加载正文） */
    int countByStatus(@Param("status") String status);

    /** 最近一次成功存证时间（epoch 秒，T9 运营汇总） */
    Long selectLatestEvidenceTime();
}
