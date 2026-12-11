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
}
