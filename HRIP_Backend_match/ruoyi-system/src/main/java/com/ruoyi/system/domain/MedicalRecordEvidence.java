package com.ruoyi.system.domain;

import lombok.Data;

import java.io.Serializable;
import java.util.Date;

/**
 * T3：病历存证记录（链上回执 + 本地状态）。
 */
@Data
public class MedicalRecordEvidence implements Serializable {
    private static final long serialVersionUID = 1L;

    public static final String STATUS_PENDING = "PENDING";
    public static final String STATUS_EVIDENCED = "EVIDENCED";
    public static final String STATUS_FAILED = "FAILED";

    private Long id;
    private Long recordId;
    private Integer versionNo;
    private String contentHash;
    private String doctorSignature;
    private String signerPubKey;
    private String txHash;
    private String blockNumber;
    private String contractAddress;
    private Long evidenceTime; // epoch seconds
    private String status;
    private String failReason;
    private Long operatorId;
    private Date createdAt;
    private Date updatedAt;

    /**
     * 是否为真实链上回执。seed 演示数据会用本地占位 marker（非真实 tx）标记已存证状态，
     * 这类记录不得作为真实链上证据对外展示。
     */
    public boolean isRealChainReceipt() {
        if (!STATUS_EVIDENCED.equals(status)) {
            return false;
        }
        if (txHash == null || txHash.isBlank()) {
            return false;
        }
        if ("demo-local-seed-not-onchain".equals(txHash)) {
            return false;
        }
        if (contractAddress == null || contractAddress.isBlank()) {
            return false;
        }
        if ("demo-local-seed".equals(contractAddress)) {
            return false;
        }
        return txHash.startsWith("0x");
    }
}
