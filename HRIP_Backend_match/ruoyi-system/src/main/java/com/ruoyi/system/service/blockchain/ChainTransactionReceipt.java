package com.ruoyi.system.service.blockchain;

/**
 * 链上原始交易回执视图（与业务存证回执分离，原样保留链上 status / to / blockNumber）。
 *
 * <p>链上 status 为 0x0（或 0）表示执行成功；status 为 null 或非 0 都不能当作成功存证。
 */
public class ChainTransactionReceipt {
    private String txHash;
    private String status;
    private String to;
    private String from;
    private String blockNumber;

    public String getTxHash() { return txHash; }
    public void setTxHash(String txHash) { this.txHash = txHash; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getTo() { return to; }
    public void setTo(String to) { this.to = to; }
    public String getFrom() { return from; }
    public void setFrom(String from) { this.from = from; }
    public String getBlockNumber() { return blockNumber; }
    public void setBlockNumber(String blockNumber) { this.blockNumber = blockNumber; }
}
