package com.ruoyi.system.mapper;

import java.util.List;
import com.ruoyi.system.domain.MedicalRecordVersion;
import org.apache.ibatis.annotations.Param;

/** 病历版本快照 数据层（T2/T3） */
public interface MedicalRecordVersionMapper {
    int insertVersion(MedicalRecordVersion version);
    MedicalRecordVersion selectByRecordAndVersion(@Param("recordId") Long recordId,
                                                  @Param("versionNo") Integer versionNo);
    List<MedicalRecordVersion> selectByRecord(Long recordId);
    Integer selectMaxVersionNo(Long recordId);

    int updateContentHashAndSignature(@Param("recordId") Long recordId,
                                      @Param("versionNo") Integer versionNo,
                                      @Param("contentHash") String contentHash,
                                      @Param("doctorSignature") String doctorSignature);

    int updateCanonicalVersion(@Param("recordId") Long recordId,
                               @Param("versionNo") Integer versionNo,
                               @Param("canonicalVersion") Integer canonicalVersion);

    /** #123：把签署时的规范化病历字段固化进版本快照，验真只从此列重算哈希。 */
    int updateSnapshot(@Param("recordId") Long recordId,
                       @Param("versionNo") Integer versionNo,
                       @Param("snapshot") String snapshot);

    /** #122：固化（或回填）该版本签署时的医生签名公钥快照。 */
    int updateSignerPubKey(@Param("recordId") Long recordId,
                           @Param("versionNo") Integer versionNo,
                           @Param("signerPubKey") String signerPubKey);
}
