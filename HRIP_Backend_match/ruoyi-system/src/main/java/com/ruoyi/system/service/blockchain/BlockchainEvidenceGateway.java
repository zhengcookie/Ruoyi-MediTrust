package com.ruoyi.system.service.blockchain;

/**
 * T3 S3：存证上链唯一边界（测试用 fake，生产用 FISCO 实现）。
 */
public interface BlockchainEvidenceGateway {

    EvidenceOnChainReceipt storeEvidence(EvidenceStoreCommand command) throws Exception;

    /**
     * 按存证键查链上实际存储的内容。验真必须走这条路，否则「可信」只是本地库的自述。
     *
     * <p>实现方在查不到时应返回 status = NOT_FOUND 的回执，而不是抛异常。
     */
    EvidenceOnChainReceipt queryEvidence(Long recordId, Integer versionNo, String contentHash) throws Exception;

    /**
     * 与 {@link #queryEvidence} 同义，另外尝试从链上事件找回写入该存证的原始交易（txHash/blockNumber）。
     *
     * <p>只有「本地缺回执、需要幂等补写」的恢复路径才需要原始交易；普通验真只需要链上内容，
     * 不应因此扫描区块。默认实现直接退化为 {@code queryEvidence}（内存 fake 的回执自带 txHash）。
     */
    default EvidenceOnChainReceipt queryEvidenceWithTx(Long recordId, Integer versionNo, String contentHash) throws Exception {
        return queryEvidence(recordId, versionNo, contentHash);
    }
}
