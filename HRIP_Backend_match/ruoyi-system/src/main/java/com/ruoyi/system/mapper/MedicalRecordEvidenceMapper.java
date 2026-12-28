package com.ruoyi.system.mapper;

import com.ruoyi.system.domain.MedicalRecordEvidence;
import org.apache.ibatis.annotations.Param;

import java.util.List;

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

    /** #127 T09 体检：全部 EVIDENCED 行（按 id 稳定排序，不含病历正文）。 */
    List<MedicalRecordEvidence> selectEvidencedForHealthCheck();

    /**
     * #127 T09 原交易回执补登：乐观条件更新，仅当行仍处于 EVIDENCED、版本号未变且 tx_hash 未被并发改动时写入。
     * 绝不修改 content_hash / doctor_signature / signer_pub_key 等签署事实。
     */
    int backfillOriginalReceipt(@Param("id") Long id,
                                @Param("expectedVersionNo") Integer expectedVersionNo,
                                @Param("expectedTxHash") String expectedTxHash,
                                @Param("txHash") String txHash,
                                @Param("blockNumber") String blockNumber,
                                @Param("contractAddress") String contractAddress);

    /**
     * #130 管理员确认重锚定：专门切换当前锚定指针到新合约交易（绕过 updateEvidence 的不可变守卫），
     * 仅当行仍 EVIDENCED 且版本号、旧 tx_hash 未变时更新；绝不改动 content_hash / doctor_signature / signer_pub_key / status。
     */
    int reanchorEvidence(@Param("id") Long id,
                         @Param("expectedVersionNo") Integer expectedVersionNo,
                         @Param("expectedTxHash") String expectedTxHash,
                         @Param("txHash") String txHash,
                         @Param("blockNumber") String blockNumber,
                         @Param("contractAddress") String contractAddress,
                         @Param("anchorContractId") Long anchorContractId,
                         @Param("anchorContractAddress") String anchorContractAddress,
                         @Param("groupId") Integer groupId,
                         @Param("evidenceTime") Long evidenceTime);
}
