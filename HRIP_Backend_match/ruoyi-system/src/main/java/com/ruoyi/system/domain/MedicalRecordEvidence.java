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
    /** seed 演示行的本地占位标记（不是真实交易哈希 / 合约地址）；只在 seed SQL 与判定处引用。 */
    public static final String SEED_TX_HASH = "demo-local-seed-not-onchain";
    public static final String SEED_CONTRACT_ADDRESS = "demo-local-seed";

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

    // ---- T02 合约登记表锚定留痕增量字段（均可空或有安全默认值）----
    private Long anchorContractId;
    private String anchorContractAddress;
    private Integer groupId;
    private String chainTxStatus;
    private String pendingTxHash;
    private Integer retryCount;
    private Date nextRetryAt;
    private String failCode;
    /** #126：最早一次发送（含超时未知）的时刻；宽限期与退避都从它起算，对账不重置它。 */
    private Date firstSentAt;
    /** #126：FAILED 时是否允许再次尝试；回执 revert/合约拒绝/超过重试上限为 false。 */
    private Boolean retryable;

    private Date createdAt;
    private Date updatedAt;

    /** #125 乐观更新前置条件：仅作为 updateEvidence 的 WHERE 参数，不映射为表列。 */
    private transient String expectedStatus;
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
        if (SEED_TX_HASH.equals(txHash)) {
            return false;
        }
        if (contractAddress == null || contractAddress.isBlank()) {
            return false;
        }
        if (SEED_CONTRACT_ADDRESS.equals(contractAddress)) {
            return false;
        }
        return txHash.startsWith("0x");
    }

    /**
     * 签署重来 / 存证失败时清空整组回执字段：四字段永远一起清，避免残留旧 tx、seed marker 或旧时间。
     * 状态与 failReason 由调用方按状态机另行设置。
     */
    public void clearReceipt() {
        this.txHash = null;
        this.blockNumber = null;
        this.contractAddress = null;
        this.evidenceTime = null;
    }
}
