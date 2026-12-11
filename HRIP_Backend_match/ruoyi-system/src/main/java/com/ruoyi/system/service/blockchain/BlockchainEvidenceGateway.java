package com.ruoyi.system.service.blockchain;

/**
 * T3 S3：存证上链唯一边界（测试用 fake，生产用 FISCO 实现）。
 */
public interface BlockchainEvidenceGateway {

    EvidenceOnChainReceipt storeEvidence(EvidenceStoreCommand command) throws Exception;

    default EvidenceOnChainReceipt queryEvidence(Long recordId, Integer versionNo, String contentHash) throws Exception {
        throw new UnsupportedOperationException("queryEvidence not implemented");
    }
}
