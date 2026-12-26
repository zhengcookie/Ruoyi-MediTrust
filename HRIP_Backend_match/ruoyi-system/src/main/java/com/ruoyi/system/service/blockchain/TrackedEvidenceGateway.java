package com.ruoyi.system.service.blockchain;

import java.util.function.Consumer;

/**
 * #126：在真正广播前就能确定交易哈希的存证网关。
 *
 * <p>实现方必须先签出交易、算出链上会用的哈希并回调 {@code pendingHashObserver}，
 * 只有回调正常返回才允许广播同一笔已签名交易；回调失败就不得发送（否则会产生无法追踪的交易）。
 * 不确定是否成功的实现应继续抛出异常或返回状态未知的回执，由上层保留 PENDING 交给对账任务。
 */
public interface TrackedEvidenceGateway extends BlockchainEvidenceGateway {

    EvidenceOnChainReceipt storeEvidenceTrackingPendingHash(Integer groupId, String contractAddress,
                                                             EvidenceStoreCommand command,
                                                             Consumer<String> pendingHashObserver) throws Exception;
}
