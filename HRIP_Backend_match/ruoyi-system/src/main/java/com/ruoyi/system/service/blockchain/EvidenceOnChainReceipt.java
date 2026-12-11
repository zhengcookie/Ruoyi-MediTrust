package com.ruoyi.system.service.blockchain;

/**
 * T3：链上存证回执。
 */
public class EvidenceOnChainReceipt {
    private String txHash;
    private String blockNumber;
    private String contractAddress;
    private Long evidenceTime; // epoch seconds
    private String status;
    private String raw;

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
    public String getRaw() { return raw; }
    public void setRaw(String raw) { this.raw = raw; }
}
