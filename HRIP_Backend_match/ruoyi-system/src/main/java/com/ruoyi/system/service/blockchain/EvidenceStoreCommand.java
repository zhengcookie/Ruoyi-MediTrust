package com.ruoyi.system.service.blockchain;

/**
 * T3：上链存证请求（幂等键 = recordId + versionNo + contentHash）。
 */
public class EvidenceStoreCommand {
    private Long recordId;
    private Integer versionNo;
    private String contentHash;
    private String doctorSignature;
    private String signerPubKey;
    private Long operatorId;

    public Long getRecordId() { return recordId; }
    public void setRecordId(Long recordId) { this.recordId = recordId; }
    public Integer getVersionNo() { return versionNo; }
    public void setVersionNo(Integer versionNo) { this.versionNo = versionNo; }
    public String getContentHash() { return contentHash; }
    public void setContentHash(String contentHash) { this.contentHash = contentHash; }
    public String getDoctorSignature() { return doctorSignature; }
    public void setDoctorSignature(String doctorSignature) { this.doctorSignature = doctorSignature; }
    public String getSignerPubKey() { return signerPubKey; }
    public void setSignerPubKey(String signerPubKey) { this.signerPubKey = signerPubKey; }
    public Long getOperatorId() { return operatorId; }
    public void setOperatorId(Long operatorId) { this.operatorId = operatorId; }
}
