package com.ruoyi.system.service.impl;

import com.ruoyi.system.service.blockchain.BlockchainEvidenceGateway;
import com.ruoyi.system.service.blockchain.EvidenceOnChainReceipt;
import com.ruoyi.system.service.blockchain.EvidenceStoreCommand;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * T3 缝 S3 的内存 fake：按真实 Evidence 合约的语义实现幂等键
 * （recordId + versionNo + contentHash），用于在不连链的情况下锁定状态机。
 *
 * <p>storeEvidence 与合约一致：同键重复提交返回既有存证，不产生新回执；
 * queryEvidence 与合约一致：查不到返回 NOT_FOUND。
 */
public class FakeBlockchainEvidenceGateway implements BlockchainEvidenceGateway {

    public static final String STATUS_EVIDENCED = "EVIDENCED";
    public static final String STATUS_NOT_FOUND = "NOT_FOUND";

    /** key -> 链上存证（不可变快照） */
    private final Map<String, EvidenceOnChainReceipt> chain = new LinkedHashMap<String, EvidenceOnChainReceipt>();
    private int storeCalls;
    private int queryCalls;
    private boolean failStore;

    @Override
    public EvidenceOnChainReceipt storeEvidence(EvidenceStoreCommand command) {
        storeCalls++;
        if (failStore) {
            throw new IllegalStateException("chain down");
        }
        String key = key(command.getRecordId(), command.getVersionNo(), command.getContentHash());
        EvidenceOnChainReceipt existing = chain.get(key);
        if (existing != null) {
            return copy(existing);
        }
        EvidenceOnChainReceipt receipt = new EvidenceOnChainReceipt();
        receipt.setTxHash("0xtx" + storeCalls);
        receipt.setBlockNumber(String.valueOf(storeCalls));
        receipt.setContractAddress("0xfake-evidence");
        receipt.setEvidenceTime(1710000000L + storeCalls);
        receipt.setStatus(STATUS_EVIDENCED);
        receipt.setContentHash(command.getContentHash());
        receipt.setDoctorSignature(command.getDoctorSignature());
        receipt.setSignerPubKey(command.getSignerPubKey());
        chain.put(key, receipt);
        return copy(receipt);
    }

    @Override
    public EvidenceOnChainReceipt queryEvidence(Long recordId, Integer versionNo, String contentHash) {
        queryCalls++;
        EvidenceOnChainReceipt found = chain.get(key(recordId, versionNo, contentHash));
        if (found == null) {
            EvidenceOnChainReceipt notFound = new EvidenceOnChainReceipt();
            notFound.setStatus(STATUS_NOT_FOUND);
            notFound.setContractAddress("0xfake-evidence");
            return notFound;
        }
        return copy(found);
    }

    /** 模拟「有人绕过链、直接改本地库」：链上仍是旧内容 */
    public void forgetAll() {
        chain.clear();
    }

    /** 模拟「别人先提交了同一版本的另一份哈希」 */
    public void tamperChainHash(Long recordId, Integer versionNo, String contentHash, String newHash) {
        chain.remove(key(recordId, versionNo, contentHash));
    }

    public int storeCalls() {
        return storeCalls;
    }

    public void setFailStore(boolean failStore) {
        this.failStore = failStore;
    }

    public int queryCalls() {
        return queryCalls;
    }

    public int size() {
        return chain.size();
    }

    private String key(Long recordId, Integer versionNo, String contentHash) {
        return recordId + "|" + versionNo + "|" + contentHash;
    }

    private EvidenceOnChainReceipt copy(EvidenceOnChainReceipt src) {
        EvidenceOnChainReceipt out = new EvidenceOnChainReceipt();
        out.setTxHash(src.getTxHash());
        out.setBlockNumber(src.getBlockNumber());
        out.setContractAddress(src.getContractAddress());
        out.setEvidenceTime(src.getEvidenceTime());
        out.setStatus(src.getStatus());
        out.setContentHash(src.getContentHash());
        out.setDoctorSignature(src.getDoctorSignature());
        out.setSignerPubKey(src.getSignerPubKey());
        return out;
    }
}