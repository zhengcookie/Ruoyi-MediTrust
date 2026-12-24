package com.ruoyi.system.service.impl;

import com.ruoyi.system.service.blockchain.BlockchainEvidenceGateway;
import com.ruoyi.system.service.blockchain.ChainTransactionReceipt;
import com.ruoyi.system.service.blockchain.EvidenceOnChainReceipt;
import com.ruoyi.system.service.blockchain.EvidenceStoreCommand;

import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * T3 缝 S3 的内存 fake：按真实 Evidence 合约的语义实现幂等键
 * （contractAddress + recordId + versionNo + contentHash），用于在不连链的情况下锁定状态机。
 *
 * <p>storeEvidence 与合约一致：同合约同键重复提交返回既有存证，不产生新回执；
 * queryEvidenceAt 与合约一致：查不到返回 NOT_FOUND。不同合约地址下的数据相互隔离。
 */
public class FakeBlockchainEvidenceGateway implements BlockchainEvidenceGateway {

    public static final String STATUS_EVIDENCED = "EVIDENCED";
    public static final String STATUS_NOT_FOUND = "NOT_FOUND";
    public static final String DEFAULT_CONTRACT_ADDRESS = "0xfake-evidence";

    /** contractAddress|recordId|versionNo|contentHash -> 链上存证（不可变快照） */
    private final Map<String, EvidenceOnChainReceipt> chain = new LinkedHashMap<String, EvidenceOnChainReceipt>();
    /** txHash -> 对应链上存证（供 queryTransactionReceipt 推导默认 to/blockNumber） */
    private final Map<String, EvidenceOnChainReceipt> txIndex = new LinkedHashMap<String, EvidenceOnChainReceipt>();
    private int storeCalls;
    private int queryCalls;
    private boolean failStore;

    private String txReceiptStatus = "0x0";
    private String txReceiptTo;
    private String txReceiptBlockNumber;
    private boolean txReceiptMissing;
    private String storeReceiptStatus = STATUS_EVIDENCED;
    /** 额外手工注入的交易回执（可模拟未走 fake.storeEvidence 的历史/异常交易） */
    private final Map<String, ChainTransactionReceipt> customTxReceipts = new LinkedHashMap<String, ChainTransactionReceipt>();

    @Override
    public EvidenceOnChainReceipt storeEvidence(EvidenceStoreCommand command) {
        return storeEvidenceAt(DEFAULT_CONTRACT_ADDRESS, command);
    }

    /** 测试辅助：向指定合约地址写入存证（模拟已部署在其它合约地址上的历史存证）。 */
    @Override
    public EvidenceOnChainReceipt storeEvidenceAt(String contractAddress, EvidenceStoreCommand command) {
        storeCalls++;
        if (failStore) {
            throw new IllegalStateException("chain down");
        }
        return doStore(address(contractAddress), command);
    }

    private EvidenceOnChainReceipt doStore(String addr, EvidenceStoreCommand command) {
        String key = key(addr, command.getRecordId(), command.getVersionNo(), command.getContentHash());
        EvidenceOnChainReceipt existing = chain.get(key);
        if (existing != null) {
            EvidenceOnChainReceipt copy = copy(existing);
            copy.setStatus(storeReceiptStatus);
            return copy;
        }
        EvidenceOnChainReceipt receipt = new EvidenceOnChainReceipt();
        receipt.setTxHash(newTxHash(addr, command, storeCalls));
        receipt.setBlockNumber(String.valueOf(storeCalls));
        receipt.setContractAddress(addr);
        receipt.setEvidenceTime(1710000000L + storeCalls);
        receipt.setStatus(STATUS_EVIDENCED);
        receipt.setContentHash(command.getContentHash());
        receipt.setDoctorSignature(command.getDoctorSignature());
        receipt.setSignerPubKey(command.getSignerPubKey());
        chain.put(key, receipt);
        txIndex.put(receipt.getTxHash(), receipt);
        EvidenceOnChainReceipt out = copy(receipt);
        out.setStatus(storeReceiptStatus);
        return out;
    }

    @Override
    public EvidenceOnChainReceipt queryEvidence(Long recordId, Integer versionNo, String contentHash) {
        return queryEvidenceAt(DEFAULT_CONTRACT_ADDRESS, recordId, versionNo, contentHash);
    }

    @Override
    public EvidenceOnChainReceipt queryEvidenceAt(String contractAddress, Long recordId, Integer versionNo, String contentHash) {
        queryCalls++;
        String addr = address(contractAddress);
        EvidenceOnChainReceipt found = chain.get(key(addr, recordId, versionNo, contentHash));
        if (found == null) {
            EvidenceOnChainReceipt notFound = new EvidenceOnChainReceipt();
            notFound.setStatus(STATUS_NOT_FOUND);
            notFound.setContractAddress(addr);
            return notFound;
        }
        return copy(found);
    }

    @Override
    public ChainTransactionReceipt queryTransactionReceipt(String txHash) {
        if (txReceiptMissing || txHash == null) {
            return null;
        }
        ChainTransactionReceipt custom = customTxReceipts.get(txHash);
        if (custom != null) {
            return custom;
        }
        EvidenceOnChainReceipt stored = txIndex.get(txHash);
        if (stored == null) {
            return null;
        }
        ChainTransactionReceipt r = new ChainTransactionReceipt();
        r.setTxHash(txHash);
        r.setStatus(txReceiptStatus);
        r.setTo(txReceiptTo != null ? txReceiptTo : stored.getContractAddress());
        r.setFrom("0xfake-sender");
        r.setBlockNumber(txReceiptBlockNumber != null ? txReceiptBlockNumber : stored.getBlockNumber());
        return r;
    }

    /** 为任意交易哈希直接注入完整回执（优先于内置推导返回；传 receipt=null 移除）。 */
    public void putTxReceipt(String txHash, ChainTransactionReceipt receipt) {
        if (receipt == null) {
            customTxReceipts.remove(txHash);
        } else {
            customTxReceipts.put(txHash, receipt);
        }
    }

    /** 模拟链上回执 status：默认 "0x0"，可设 null（回执无状态）或非0（如 "0x1"）。 */
    public void setTxReceiptStatus(String txReceiptStatus) {
        this.txReceiptStatus = txReceiptStatus;
    }

    /** 覆盖链上回执 to 地址；传 null 恢复为存证实际写入的合约地址。 */
    public void setTxReceiptTo(String txReceiptTo) {
        this.txReceiptTo = txReceiptTo;
    }

    /** 覆盖链上回执区块高度；传 null 恢复为存证所在区块高度。 */
    public void setTxReceiptBlockNumber(String txReceiptBlockNumber) {
        this.txReceiptBlockNumber = txReceiptBlockNumber;
    }

    /** true 时 queryTransactionReceipt 一律返回 null（模拟链上查无此交易回执）。 */
    public void setTxReceiptMissing(boolean txReceiptMissing) {
        this.txReceiptMissing = txReceiptMissing;
    }

    /** 覆盖 storeEvidence 返回回执的 status（默认 EVIDENCED，可设 null）。 */
    public void setStoreReceiptStatus(String storeReceiptStatus) {
        this.storeReceiptStatus = storeReceiptStatus;
    }

    /** 模拟「有人绕过链、直接改本地库」：链上仍是旧内容 */
    public void forgetAll() {
        chain.clear();
        txIndex.clear();
        customTxReceipts.clear();
    }

    /** 模拟「别人先提交了同一版本的另一份哈希」 */
    public void tamperChainHash(Long recordId, Integer versionNo, String contentHash, String newHash) {
        String suffix = "|" + recordId + "|" + versionNo + "|" + contentHash;
        java.util.Iterator<Map.Entry<String, EvidenceOnChainReceipt>> it = chain.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, EvidenceOnChainReceipt> e = it.next();
            if (e.getKey().endsWith(suffix)) {
                txIndex.remove(e.getValue().getTxHash());
                it.remove();
            }
        }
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

    private String address(String contractAddress) {
        return contractAddress == null || contractAddress.trim().isEmpty() ? DEFAULT_CONTRACT_ADDRESS : contractAddress.trim();
    }

    private String key(String addr, Long recordId, Integer versionNo, String contentHash) {
        String normalizedAddr = addr.toLowerCase();
        return normalizedAddr + "|" + recordId + "|" + (versionNo == null ? 1 : versionNo) + "|" + contentHash;
    }

    private String newTxHash(String addr, EvidenceStoreCommand command, int seq) {
        try {
            String seed = addr + "|" + command.getRecordId() + "|" + command.getVersionNo() + "|" + command.getContentHash() + "|" + seq;
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(seed.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder("0x");
            for (byte b : digest) {
                sb.append(String.format("%02x", b & 0xff));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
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
