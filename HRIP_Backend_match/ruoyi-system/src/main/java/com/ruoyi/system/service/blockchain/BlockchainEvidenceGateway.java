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

    /**
     * 按指定合约地址读取链上存证（多合约并存时按证据锚定地址查询，不依赖当前默认合约配置）。
     *
     * <p>默认抛出 UnsupportedOperationException：旧实现若未覆写，绝不静默退回默认地址造成错地址误判。
     */
    default EvidenceOnChainReceipt queryEvidenceAt(String contractAddress, Long recordId, Integer versionNo, String contentHash) throws Exception {
        throw new UnsupportedOperationException("当前链网关未实现按指定合约地址读取存证: queryEvidenceAt");
    }

    /**
     * 按交易哈希查询链上原始交易回执。
     *
     * <p>返回的 {@link ChainTransactionReceipt#getStatus()} 为链上原始状态（含 null），不做归一化；
     * 链上不存在该回执时返回 null；节点不可达时抛出异常由上层区分「不可用」与「不一致」。
     */
    default ChainTransactionReceipt queryTransactionReceipt(String txHash) throws Exception {
        throw new UnsupportedOperationException("当前链网关未实现按交易哈希查询回执: queryTransactionReceipt");
    }

    /** 按证据所在群组查询原始交易回执（默认沿用单群组实现，多群组网关覆写以选对链客户端）。 */
    default ChainTransactionReceipt queryTransactionReceipt(Integer groupId, String txHash) throws Exception {
        return queryTransactionReceipt(txHash);
    }

    /**
     * 按指定合约地址写入存证（T02：新存证写入当前 ACTIVE_WRITE 合约）。
     *
     * <p>默认抛出 UnsupportedOperationException：旧实现若未覆写，绝不静默写入默认合约造成锚定地址错误。
     */
    default EvidenceOnChainReceipt storeEvidenceAt(String contractAddress, EvidenceStoreCommand command) throws Exception {
        throw new UnsupportedOperationException("当前链网关未实现按指定合约地址写入存证: storeEvidenceAt");
    }

    /** 按群组 + 合约地址写入存证（默认沿用单群组 storeEvidenceAt 实现）。 */
    default EvidenceOnChainReceipt storeEvidenceAt(Integer groupId, String contractAddress, EvidenceStoreCommand command) throws Exception {
        return storeEvidenceAt(contractAddress, command);
    }

    /** 按群组 + 合约地址查询存证（默认委托 {@link #queryEvidenceAt(String, Long, Integer, String)}，保持失败关闭语义）。 */
    default EvidenceOnChainReceipt queryEvidenceAt(Integer groupId, String contractAddress, Long recordId, Integer versionNo, String contentHash) throws Exception {
        return queryEvidenceAt(contractAddress, recordId, versionNo, contentHash);
    }

    /** 恢复路径专用：按证据自身锚定地址 + 群组查询并补回原始交易哈希。 */
    default EvidenceOnChainReceipt queryEvidenceWithTxAt(Integer groupId, String contractAddress, Long recordId, Integer versionNo, String contentHash) throws Exception {
        return queryEvidenceAt(groupId, contractAddress, recordId, versionNo, contentHash);
    }

    /**
     * #127 T09：事件回扫定位某 (recordId, versionNo, contentHash) 在该锚定合约上发生过的原始 EvidenceStored 交易。
     *
     * <p>只读操作，绝不发送交易；只返回已确认包含匹配事件的原始交易哈希与区块高度，找不到时返回 null。
     * 实现方只缓存正向命中结果，未命中结果绝不写负缓存。
     */
    default EvidenceOnChainReceipt findEvidenceTransaction(Integer groupId, String contractAddress,
                                                           Long recordId, Integer versionNo, String contentHash) throws Exception {
        EvidenceOnChainReceipt out = queryEvidenceWithTxAt(groupId, contractAddress, recordId, versionNo, contentHash);
        if (out == null || out.getTxHash() == null || out.getTxHash().trim().isEmpty()) {
            return null;
        }
        return out;
    }
}
