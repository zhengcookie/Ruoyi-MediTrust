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
}
