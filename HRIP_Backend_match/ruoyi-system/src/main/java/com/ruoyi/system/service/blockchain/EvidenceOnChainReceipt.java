package com.ruoyi.system.service.blockchain;

/**
 * T3：链上存证回执。
 *
 * <p>storeEvidence 只填交易回执字段；queryEvidence 会额外带回链上实际存储的
 * contentHash / doctorSignature / signerPubKey，验真时用来和本地库比对——
 * 「本地库说有回执」和「链上真的有这笔存证」是两件事，只有后者能证明没被改库。
 */
public class EvidenceOnChainReceipt {
    private String txHash;
    private String blockNumber;
    private String contractAddress;
    private Long evidenceTime; // epoch seconds
    private String status;
    /** 链上实际存储的内容哈希（queryEvidence 才有） */
    private String contentHash;
    /** 链上实际存储的医生签名（queryEvidence 才有） */
    private String doctorSignature;
    /** 链上实际存储的签名公钥（queryEvidence 才有） */
    private String signerPubKey;

    public String getTxHash() { return txHash; }
    public void setTxHash(String txHash) { this.txHash = txHash; }
    public String getBlockNumber() { return blockNumber; }
    public void setBlockNumber(String blockNumber) { this.blockNumber = blockNumber; }
    public String getContractAddress() { return contractAddress; }
    public void setContractAddress(String contractAddress) { this.contractAddress = contractAddress; }
    public Long getEvidenceTime() { return evidenceTime; }
    public void setEvidenceTime(Long evidenceTime) { this.evidenceTime = evidenceTime; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getContentHash() { return contentHash; }
    public void setContentHash(String contentHash) { this.contentHash = contentHash; }
    public String getDoctorSignature() { return doctorSignature; }
    public void setDoctorSignature(String doctorSignature) { this.doctorSignature = doctorSignature; }
    public String getSignerPubKey() { return signerPubKey; }
    public void setSignerPubKey(String signerPubKey) { this.signerPubKey = signerPubKey; }
}
