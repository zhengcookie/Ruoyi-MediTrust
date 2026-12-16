package com.ruoyi.system.service.impl;

import com.ruoyi.system.contract.MedicalEvidence;
import com.ruoyi.system.service.blockchain.BlockchainEvidenceGateway;
import com.ruoyi.system.service.blockchain.EvidenceOnChainReceipt;
import com.ruoyi.system.service.blockchain.EvidenceStoreCommand;
import org.fisco.bcos.sdk.abi.datatypes.generated.tuples.generated.Tuple8;
import org.fisco.bcos.sdk.client.Client;
import org.fisco.bcos.sdk.client.protocol.response.BcosBlock;
import org.fisco.bcos.sdk.crypto.keypair.CryptoKeyPair;
import org.fisco.bcos.sdk.model.TransactionReceipt;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;

import java.math.BigInteger;
import java.time.Instant;

/**
 * T3 FISCO 存证网关：S3 的唯一链边界实现。
 * 仅依赖独立 Evidence 合约，不触碰旧 MedicalPlatform 业务写路径。
 */
@Service
public class FiscoBlockchainEvidenceGateway implements BlockchainEvidenceGateway {

    @Autowired
    @Lazy
    private Client client;

    @Autowired
    @Lazy
    private CryptoKeyPair cryptoKeyPair;

    @Value("${fisco.contractAddress.evidence:}")
    private String evidenceContractAddress;

    @Override
    public EvidenceOnChainReceipt storeEvidence(EvidenceStoreCommand command) throws Exception {
        try {
            return doStoreEvidence(command);
        } finally {
            com.ruoyi.system.service.blockchain.ChainInterrupts.clearIfLeaked("storeEvidence");
        }
    }

    private EvidenceOnChainReceipt doStoreEvidence(EvidenceStoreCommand command) throws Exception {
        String addr = requireAddress();
        MedicalEvidence contract = MedicalEvidence.load(addr, client, cryptoKeyPair);
        TransactionReceipt receipt = contract.storeEvidence(
                BigInteger.valueOf(command.getRecordId()),
                BigInteger.valueOf(command.getVersionNo() == null ? 1 : command.getVersionNo()),
                nvl(command.getContentHash()),
                nvl(command.getDoctorSignature()),
                nvl(command.getSignerPubKey()));
        if (receipt == null) {
            throw new IllegalStateException("empty transaction receipt");
        }
        if (receipt.getStatus() != null && !"0x0".equalsIgnoreCase(receipt.getStatus()) && !"0".equals(receipt.getStatus())) {
            String msg = receipt.getMessage();
            throw new IllegalStateException("chain tx failed status=" + receipt.getStatus() + (msg == null ? "" : (":" + msg)));
        }
        EvidenceOnChainReceipt out = new EvidenceOnChainReceipt();
        out.setTxHash(receipt.getTransactionHash());
        out.setBlockNumber(receipt.getBlockNumber());
        out.setContractAddress(addr);
        out.setEvidenceTime(resolveBlockTimestamp(receipt.getBlockNumber()));
        out.setStatus("EVIDENCED");
        out.setContentHash(command.getContentHash());
        out.setDoctorSignature(command.getDoctorSignature());
        out.setSignerPubKey(command.getSignerPubKey());
        return out;
    }

    @Override
    public EvidenceOnChainReceipt queryEvidence(Long recordId, Integer versionNo, String contentHash) throws Exception {
        try {
            return doQueryEvidence(recordId, versionNo, contentHash);
        } finally {
            com.ruoyi.system.service.blockchain.ChainInterrupts.clearIfLeaked("queryEvidence");
        }
    }

    private EvidenceOnChainReceipt doQueryEvidence(Long recordId, Integer versionNo, String contentHash) throws Exception {
        String addr = requireAddress();
        MedicalEvidence contract = MedicalEvidence.load(addr, client, cryptoKeyPair);
        Tuple8<BigInteger, BigInteger, String, String, String, String, BigInteger, Boolean> t =
                contract.getEvidence(BigInteger.valueOf(recordId), BigInteger.valueOf(versionNo == null ? 1 : versionNo), nvl(contentHash));
        EvidenceOnChainReceipt out = new EvidenceOnChainReceipt();
        out.setContractAddress(addr);
        if (t == null || t.getValue8() == null || !t.getValue8()) {
            out.setStatus("NOT_FOUND");
            return out;
        }
        out.setStatus("EVIDENCED");
        // 链上实际存了什么，就回什么：验真要比对的是链上值，不是本地库的自述
        out.setContentHash(t.getValue3());
        out.setDoctorSignature(t.getValue4());
        out.setSignerPubKey(t.getValue5());
        // 合约里存的是毫秒时间戳，对外统一成秒，和 storeEvidence 的口径一致
        Long chainTs = t.getValue7() != null ? t.getValue7().longValue() : null;
        out.setEvidenceTime(chainTs == null ? null : (chainTs > 10_000_000_000L ? chainTs / 1000L : chainTs));
        return out;
    }

    private String requireAddress() {
        if (evidenceContractAddress == null || evidenceContractAddress.trim().isEmpty()) {
            throw new IllegalStateException("fisco.contractAddress.evidence 未配置，请先部署 Evidence 合约并配置地址");
        }
        return evidenceContractAddress.trim();
    }

    private Long resolveBlockTimestamp(String blockNumber) {
        try {
            if (blockNumber == null) return Instant.now().getEpochSecond();
            BigInteger bn = blockNumber.startsWith("0x") ? new BigInteger(blockNumber.substring(2), 16) : new BigInteger(blockNumber);
            BcosBlock block = client.getBlockByNumber(bn, false);
            if (block != null && block.getBlock() != null && block.getBlock().getTimestamp() != null) {
                String ts = block.getBlock().getTimestamp();
                BigInteger v = ts.startsWith("0x") ? new BigInteger(ts.substring(2), 16) : new BigInteger(ts);
                // FISCO returns ms timestamp
                long l = v.longValue();
                return l > 10_000_000_000L ? l / 1000L : l;
            }
        } catch (Exception ignored) {
            // fall back to now
        }
        return Instant.now().getEpochSecond();
    }

    private String nvl(String s) {
        return s == null ? "" : s;
    }
}
