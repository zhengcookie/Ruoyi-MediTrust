package com.ruoyi.system.service.impl;

import com.ruoyi.system.contract.MedicalEvidence;
import com.ruoyi.system.service.blockchain.BlockchainEvidenceGateway;
import com.ruoyi.system.service.blockchain.ChainTransactionReceipt;
import com.ruoyi.system.service.blockchain.EvidenceOnChainReceipt;
import com.ruoyi.system.service.blockchain.EvidenceStoreCommand;
import com.ruoyi.system.service.blockchain.PreBroadcastEvidenceException;
import com.ruoyi.system.service.blockchain.TrackedEvidenceGateway;
import org.fisco.bcos.sdk.BcosSDK;
import org.fisco.bcos.sdk.abi.FunctionEncoder;
import org.fisco.bcos.sdk.abi.FunctionReturnDecoder;
import org.fisco.bcos.sdk.abi.datatypes.Function;
import org.fisco.bcos.sdk.abi.datatypes.Type;
import org.fisco.bcos.sdk.abi.datatypes.Utf8String;
import org.fisco.bcos.sdk.abi.datatypes.generated.Uint256;
import org.fisco.bcos.sdk.abi.TypeReference;
import org.fisco.bcos.sdk.abi.datatypes.generated.tuples.generated.Tuple8;
import org.fisco.bcos.sdk.client.Client;
import org.fisco.bcos.sdk.client.protocol.response.BcosBlock;
import org.fisco.bcos.sdk.client.protocol.response.BcosTransactionReceipt;
import org.fisco.bcos.sdk.config.ConfigOption;
import org.fisco.bcos.sdk.config.exceptions.ConfigException;
import org.fisco.bcos.sdk.config.model.ConfigProperty;
import org.fisco.bcos.sdk.crypto.hash.Keccak256;
import org.fisco.bcos.sdk.crypto.keypair.CryptoKeyPair;
import org.fisco.bcos.sdk.model.TransactionReceipt;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.annotation.PreDestroy;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.Arrays;
import java.util.Collections;
import java.util.function.Consumer;
import org.fisco.bcos.sdk.transaction.codec.encode.TransactionEncoderService;
import org.fisco.bcos.sdk.transaction.model.gas.DefaultGasProvider;
import org.fisco.bcos.sdk.transaction.model.po.RawTransaction;
import org.fisco.bcos.sdk.utils.Hex;
import org.fisco.bcos.sdk.utils.Numeric;

/**
 * T3 FISCO 存证网关：S3 的唯一链边界实现。
 * 仅依赖独立 Evidence 合约，不触碰旧 MedicalPlatform 业务写路径。
 */
@Service
public class FiscoBlockchainEvidenceGateway implements TrackedEvidenceGateway {

    private static final Logger log = LoggerFactory.getLogger(FiscoBlockchainEvidenceGateway.class);

    @Autowired(required = false)
    private ConfigProperty configProperty;

    @Autowired(required = false)
    private ConfigOption configOption;

    @Value("${fisco.groupId:1}")
    private Integer groupId = 1;

    @Value("${fisco.contractAddress.evidence:}")
    private String evidenceContractAddress;

    /**
     * #129：热账户「带口令的加密 PEM」路径（HotAccountPem 格式；不是 SDK 的明文 PKCS#8 PEM）。
     * 留空表示未配置热账户，SDK 会生成随机只读密钥，链上写入会被拒绝。
     */
    @Value("${fisco.account.accountFilePath:}")
    private String hotAccountFilePath;

    /** #129：热账户加密 PEM 的口令，仅来自环境变量 FISCO_ACCOUNT_PASSWORD；绝不写入日志。 */
    @Value("${fisco.account.password:}")
    private String hotAccountPassword;

    /**
     * 找回原始交易时最多向回扫描的区块数（含链尖）。链可以无限增长，扫描必须有上界，
     * 否则一条链上无存证的记录或一笔很旧的存证会把一次请求变成全链扫描。
     */
    @Value("${fisco.tx-recovery.max-blocks:1000}")
    private long txRecoveryMaxBlocks = 1000;

    /**
     * 历史体检/补登回扫「当年」原始存证事件的最大区块窗口（独立于日常对账的小窗口，默认 100 万区块）。
     * 正向命中后按存证键缓存，重复查询不再扫链。
     */
    @Value("${fisco.tx-recovery.historical-max-blocks:1000000}")
    private long historicalRecoveryMaxBlocks = 1000000L;

    /** 找回结果缓存上限（按 recordId+versionNo+contentHash 作键，LRU 淘汰） */
    static final int TX_CACHE_MAX_ENTRIES = 512;

    /** FISCO SDK 的 Client/CryptoKeyPair 只在真正访问链时创建，避免节点离线时启动/验真受 Spring bean 创建失败阻断。 */
    private volatile Client client;
    private volatile CryptoKeyPair cryptoKeyPair;
    /** SDK 持有连接、线程池与群组客户端；必须与 client 一起保存，失败或 Bean 销毁时关闭。 */
    private volatile BcosSDK sdk;
    /** 关闭后不再允许重新建连，避免销毁与探活并发时留下无人回收的 SDK。 */
    private volatile boolean closed;

    /** 非默认群组的链上 Client 缓存（群组号 -> Client），按需懒加载。 */
    private final Map<Integer, Client> groupClients = new java.util.concurrent.ConcurrentHashMap<>();
    /** 每个非默认群组 Client 所属的 SDK，随 Client 一同创建、复用和关闭。 */
    private final Map<Integer, BcosSDK> groupSdks = new java.util.concurrent.ConcurrentHashMap<>();

    protected BcosSDK createSdk(ConfigOption option) {
        return new BcosSDK(option);
    }

    private ConfigOption resolveConfigOption() throws ConfigException {
        ConfigOption option = configOption;
        if (option != null) {
            return option;
        }
        if (configProperty == null) {
            throw new IllegalStateException("FISCO 配置缺失：无法创建链上 Client");
        }
        return new ConfigOption(configProperty);
    }

    private synchronized Client clientForGroup(Integer targetGroupId) throws ConfigException {
        if (closed) {
            throw new IllegalStateException("FISCO 网关已关闭，无法创建链上 Client");
        }
        int defaultGid = groupId == null ? 1 : groupId;
        int gid = targetGroupId == null ? defaultGid : targetGroupId;
        if (gid == defaultGid) {
            ensureChainClient();
            return client;
        }
        Client cached = groupClients.get(gid);
        if (cached != null) {
            return cached;
        }
        ConfigOption option = resolveConfigOption();
        BcosSDK createdSdk = null;
        try {
            createdSdk = createSdk(option);
            Client created = createdSdk.getClient(gid);
            if (created == null) {
                throw new IllegalStateException("FISCO SDK 未返回群组 " + gid + " 的 Client");
            }
            // #129：每个群组 Client 的 CryptoSuite 都注入同一把解密后的热账户密钥。
            applyHotAccountKeyPair(created, gid);
            groupSdks.put(gid, createdSdk);
            groupClients.put(gid, created);
            return created;
        } catch (RuntimeException e) {
            stopSdk(createdSdk, e);
            throw e;
        }
    }

    private CryptoKeyPair keyPairForClient(Client targetClient, Integer targetGroupId) {
        int defaultGid = groupId == null ? 1 : groupId;
        if (targetGroupId == null || targetGroupId == defaultGid || targetClient == this.client) {
            return cryptoKeyPair;
        }
        return targetClient.getCryptoSuite().getCryptoKeyPair();
    }

    private static final class TxLocation {
        final String txHash;
        final String blockNumber;

        TxLocation(String txHash, String blockNumber) {
            this.txHash = txHash;
            this.blockNumber = blockNumber;
        }
    }

    /** 只缓存确认命中的 TxLocation，不使用 Optional 负缓存。 */
    private final Map<String, TxLocation> txLocationCache =
            Collections.synchronizedMap(new LinkedHashMap<String, TxLocation>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, TxLocation> eldest) {
                    return size() > TX_CACHE_MAX_ENTRIES;
                }
            });

    private synchronized void ensureChainClient() throws ConfigException {
        if (closed) {
            throw new IllegalStateException("FISCO 网关已关闭，无法创建链上 Client");
        }
        if (client != null && cryptoKeyPair != null) {
            return;
        }
        ConfigOption option = resolveConfigOption();
        int gid = groupId == null ? 1 : groupId;
        BcosSDK createdSdk = null;
        try {
            createdSdk = createSdk(option);
            Client created = createdSdk.getClient(gid);
            if (created == null) {
                throw new IllegalStateException("FISCO SDK 未返回群组 " + gid + " 的 Client");
            }
            CryptoKeyPair createdKeyPair = created.getCryptoSuite().getCryptoKeyPair();
            if (createdKeyPair == null) {
                throw new IllegalStateException("FISCO SDK 未返回群组 " + gid + " 的账户密钥");
            }
            createdKeyPair = applyHotAccountKeyPair(created, createdKeyPair, gid);
            this.sdk = createdSdk;
            this.cryptoKeyPair = createdKeyPair;
            this.client = created;
        } catch (RuntimeException e) {
            stopSdk(createdSdk, e);
            throw e;
        }
    }

    /**
     * #129：把配置的热账户「带口令的加密 PEM」解密并注入目标群组 Client 的 CryptoSuite。
     *
     * <p>为什么不在 ApplicationContext 里配 accountFilePath/password 交给 SDK：FISCO Java SDK 2.9.1 的
     * PEMKeyStore 只认明文 PKCS#8 PEM、完全忽略 password；把明文私钥路径给 SDK 等于口令无效。
     * 因此 SDK 层不配置任何账户，由网关拿到 Client 后自行用 {@link com.ruoyi.system.service.blockchain.HotAccountPem}
     * 解密（PBKDF2-HMAC-SHA256 + AES-256-GCM）并把派生出的 CryptoKeyPair 设回 CryptoSuite。
     *
     * <p>未配置路径（为空）时保持 SDK 行为不变；配置了路径但口令为空时 fail-closed，绝不空口令加载私钥。
     */
    private CryptoKeyPair applyHotAccountKeyPair(Client targetClient, CryptoKeyPair sdkKeyPair, int gid) {
        String path = hotAccountFilePath == null ? "" : hotAccountFilePath.trim();
        if (path.isEmpty()) {
            return sdkKeyPair;
        }
        if (hotAccountPassword == null || hotAccountPassword.isEmpty()) {
            throw new IllegalStateException("热账户 PEM 已配置但口令为空：请通过环境变量 FISCO_ACCOUNT_PASSWORD 提供口令");
        }
        try {
            CryptoKeyPair hotKeyPair = com.ruoyi.system.service.blockchain.HotAccountPem.loadKeyPair(
                    java.nio.file.Paths.get(path), hotAccountPassword.toCharArray());
            targetClient.getCryptoSuite().setCryptoKeyPair(hotKeyPair);
            log.info("FISCO 网关已加载群组 {} 的受口令保护热账户: {}", gid, hotKeyPair.getAddress());
            return hotKeyPair;
        } catch (RuntimeException e) {
            throw new IllegalStateException("FISCO 热账户加载失败: " + e.getMessage(), e);
        }
    }

    /** 非默认群组：仅当配置了热账户 PEM 时注入解密后的密钥，否则保持 SDK 自身加载的账户。 */
    private void applyHotAccountKeyPair(Client targetClient, int gid) {
        String path = hotAccountFilePath == null ? "" : hotAccountFilePath.trim();
        if (path.isEmpty()) {
            return;
        }
        applyHotAccountKeyPair(targetClient, targetClient.getCryptoSuite().getCryptoKeyPair(), gid);
    }

    /** 保留原始建连异常；清理失败的异常附在其 suppressed 中，避免掩盖根因。 */
    private void stopSdk(BcosSDK target, RuntimeException failure) {
        if (target == null) {
            return;
        }
        try {
            target.stopAll();
        } catch (RuntimeException cleanupFailure) {
            if (failure != null) {
                failure.addSuppressed(cleanupFailure);
            } else {
                log.warn("FISCO SDK 关闭失败: {}", cleanupFailure.toString());
            }
        }
    }

    /** Spring 销毁单例时回收所有懒加载的 SDK（连接、线程池与群组 Client）。 */
    @PreDestroy
    public synchronized void destroy() {
        closed = true;
        BcosSDK defaultSdk = this.sdk;
        this.sdk = null;
        this.client = null;
        this.cryptoKeyPair = null;
        List<BcosSDK> toStop = new ArrayList<>();
        if (defaultSdk != null) {
            toStop.add(defaultSdk);
        }
        toStop.addAll(groupSdks.values());
        groupSdks.clear();
        groupClients.clear();
        Set<BcosSDK> stopped = new HashSet<>();
        for (BcosSDK target : toStop) {
            if (stopped.add(target)) {
                stopSdk(target, null);
            }
        }
    }

    /** 供链探活与区块元信息使用：成功后返回已建连的 Client，失败则抛出连接异常由调用方降级。 */
    public Client requireChainClient() throws ConfigException {
        ensureChainClient();
        return client;
    }

    @Override
    public EvidenceOnChainReceipt storeEvidence(EvidenceStoreCommand command) throws Exception {
        try {
            return doStoreEvidence(command);
        } finally {
            com.ruoyi.system.service.blockchain.ChainInterrupts.clearIfLeaked("storeEvidence");
        }
    }

    private EvidenceOnChainReceipt doStoreEvidence(EvidenceStoreCommand command) throws Exception {
        return doStoreEvidence(requireAddress(), command, null);
    }

    private EvidenceOnChainReceipt doStoreEvidence(String contractAddress, EvidenceStoreCommand command, Integer targetGroupId) throws Exception {
        String addr = requireAddress(contractAddress);
        Client targetClient = clientForGroup(targetGroupId);
        CryptoKeyPair targetKeyPair = keyPairForClient(targetClient, targetGroupId);
        MedicalEvidence contract = MedicalEvidence.load(addr, targetClient, targetKeyPair);
        TransactionReceipt receipt = contract.storeEvidence(
                BigInteger.valueOf(command.getRecordId()),
                BigInteger.valueOf(command.getVersionNo() == null ? 1 : command.getVersionNo()),
                nvl(command.getContentHash()),
                nvl(command.getDoctorSignature()),
                nvl(command.getSignerPubKey()));
        return toEvidenceReceipt(receipt, addr, targetClient, command);
    }

    /**
     * #126：预签名存证。先用 SDK 2.9.1 的 TransactionEncoderService 对固定字段（含发送前确定的
     * randomid / blockLimit）签名，交易哈希 = keccak(RLP(已签名字节))；在广播前把该哈希交给
     * 观察者持久化为 pending_tx_hash，随后把<b>同一份</b> signedData 原样广播一次。
     * 这样「节点已收包但客户端超时」时，对账任务能按哈希查回真实回执，而无需重发交易。
     *
     * <p>预签名所需的节点信息（blockLimit / chainId / groupId / cryptoSuite）拿不到或 mock
     * 客户端不完整时，在观察者被调用之前抛出 {@link PreBroadcastEvidenceException}（保证未广播），
     * 由上层回退旧路径或保持 PENDING，绝不出现「观察者已记录哈希却走另一笔交易」。
     * 广播后的结果未知一律抛出，由上层保持 PENDING 并等待对账；绝不在本方法内重试广播。
     */
    @Override
    public EvidenceOnChainReceipt storeEvidenceTrackingPendingHash(Integer targetGroupId, String contractAddress,
            EvidenceStoreCommand command, Consumer<String> pendingHashObserver) throws Exception {
        try {
            // 未注册锚定时沿用网关默认存证合约地址（与 legacy storeEvidence 路径同一口径）。
            String addr = requireAddress(contractAddress == null || contractAddress.trim().isEmpty()
                    ? evidenceContractAddress : contractAddress);
            Client targetClient = clientForGroup(targetGroupId);
            CryptoKeyPair targetKeyPair = keyPairForClient(targetClient, targetGroupId);
            String signedData;
            String predictedHash;
            try {
                RawTransaction raw = buildRawTransaction(targetClient, addr, command);
                TransactionEncoderService encoder = new TransactionEncoderService(targetClient.getCryptoSuite());
                signedData = encoder.encodeAndSign(raw, targetKeyPair);
                predictedHash = Numeric.toHexString(targetClient.getCryptoSuite().hash(
                        Hex.decode(Numeric.cleanHexPrefix(signedData))));
            } catch (Exception preSignFailure) {
                // 尚未广播：抛出专用异常，由上层决定回退旧路径（并计入重试次数）或仅保持 PENDING，绝不重复广播。
                throw new PreBroadcastEvidenceException("预签名条件不满足，未广播交易: " + preSignFailure.getMessage(), preSignFailure);
            }
            if (pendingHashObserver != null) {
                pendingHashObserver.accept(predictedHash);
            }
            TransactionReceipt receipt = targetClient.sendRawTransactionAndGetReceipt(signedData);
            if (receipt != null && receipt.getTransactionHash() != null && !receipt.getTransactionHash().trim().isEmpty()
                    && !receipt.getTransactionHash().trim().equalsIgnoreCase(predictedHash)) {
                throw new IllegalStateException("broadcast receipt txHash mismatch: expected " + predictedHash
                        + " but got " + receipt.getTransactionHash());
            }
            if (receipt == null) {
                throw new IllegalStateException("empty transaction receipt");
            }
            return toEvidenceReceipt(receipt, addr, targetClient, command);
        } finally {
            com.ruoyi.system.service.blockchain.ChainInterrupts.clearIfLeaked("storeEvidenceTrackingPendingHash");
        }
    }

    @SuppressWarnings("unchecked")
    private RawTransaction buildRawTransaction(Client targetClient, String addr, EvidenceStoreCommand command) {
        Function function = new Function(
                MedicalEvidence.FUNC_STOREEVIDENCE,
                Arrays.<Type>asList(
                        new Uint256(BigInteger.valueOf(command.getRecordId())),
                        new Uint256(BigInteger.valueOf(command.getVersionNo() == null ? 1 : command.getVersionNo())),
                        new Utf8String(nvl(command.getContentHash())),
                        new Utf8String(nvl(command.getDoctorSignature())),
                        new Utf8String(nvl(command.getSignerPubKey()))),
                Collections.<TypeReference<?>>emptyList());
        String data = new FunctionEncoder(targetClient.getCryptoSuite()).encode(function);
        BigInteger blockLimit = targetClient.getBlockLimit();
        String chainIdHex = targetClient.getClientNodeVersion().getNodeVersion().getChainId();
        Integer gid = targetClient.getGroupId();
        if (blockLimit == null || chainIdHex == null || chainIdHex.trim().isEmpty() || gid == null
                || targetClient.getCryptoSuite() == null) {
            throw new IllegalStateException("client lacks blockLimit/chainId/groupId/cryptoSuite for pre-signing");
        }
        BigInteger chainId = chainIdHex.trim().startsWith("0x")
                ? new BigInteger(chainIdHex.trim().substring(2), 16) : new BigInteger(chainIdHex.trim());
        BigInteger randomId = new BigInteger(250, java.util.concurrent.ThreadLocalRandom.current());
        return RawTransaction.createTransaction(randomId, DefaultGasProvider.GAS_PRICE, DefaultGasProvider.GAS_LIMIT,
                blockLimit, addr, BigInteger.ZERO, data, chainId, BigInteger.valueOf(gid), "");
    }

    private EvidenceOnChainReceipt toEvidenceReceipt(TransactionReceipt receipt, String addr, Client targetClient,
            EvidenceStoreCommand command) {
        // #124：拿不到回执状态不能当成成功；只有明确 0x0/0 才是执行成功，成功后再归一化为 EVIDENCED。
        if (receipt.getStatus() == null || receipt.getStatus().trim().isEmpty()) {
            throw new IllegalStateException("empty receipt status: cannot confirm on-chain storeEvidence");
        }
        if (!isSuccessfulReceiptStatus(receipt.getStatus())) {
            String msg = receipt.getMessage();
            throw new IllegalStateException("chain tx failed status=" + receipt.getStatus() + (msg == null ? "" : (":" + msg)));
        }
        EvidenceOnChainReceipt out = new EvidenceOnChainReceipt();
        out.setTxHash(receipt.getTransactionHash());
        out.setBlockNumber(receipt.getBlockNumber());
        out.setContractAddress(addr);
        out.setEvidenceTime(resolveBlockTimestamp(receipt.getBlockNumber(), targetClient));
        out.setStatus("EVIDENCED");
        out.setContentHash(command.getContentHash());
        out.setDoctorSignature(command.getDoctorSignature());
        out.setSignerPubKey(command.getSignerPubKey());
        return out;
    }

    @Override
    public EvidenceOnChainReceipt queryEvidence(Long recordId, Integer versionNo, String contentHash) throws Exception {
        try {
            return doQueryEvidence(requireAddress(), recordId, versionNo, contentHash);
        } finally {
            com.ruoyi.system.service.blockchain.ChainInterrupts.clearIfLeaked("queryEvidence");
        }
    }

    @Override
    public EvidenceOnChainReceipt queryEvidenceAt(String contractAddress, Long recordId, Integer versionNo, String contentHash) throws Exception {
        try {
            return doQueryEvidence(requireAddress(contractAddress), recordId, versionNo, contentHash);
        } finally {
            com.ruoyi.system.service.blockchain.ChainInterrupts.clearIfLeaked("queryEvidenceAt");
        }
    }

    /**
     * 恢复路径专用：在 {@link #queryEvidence} 的结果上补回原始交易位置。
     * 只在调用方明确需要 txHash（本地缺回执的幂等补写）时使用；普通验真走 {@link #queryEvidence}，不扫区块。
     */
    @Override
    public EvidenceOnChainReceipt queryEvidenceWithTx(Long recordId, Integer versionNo, String contentHash) throws Exception {
        try {
            EvidenceOnChainReceipt out = doQueryEvidence(requireAddress(), recordId, versionNo, contentHash);
            if (out != null && "EVIDENCED".equals(out.getStatus())) {
                fillTxFromEvent(out, requireAddress(), recordId, versionNo == null ? 1 : versionNo, nvl(contentHash));
            }
            return out;
        } finally {
            com.ruoyi.system.service.blockchain.ChainInterrupts.clearIfLeaked("queryEvidence");
        }
    }

    /**
     * 按交易哈希读取链上原始回执：不吞掉节点异常（供上层区分链不可用），也不归一化 status（null 原样返回）。
     */
    @Override
    public ChainTransactionReceipt queryTransactionReceipt(String txHash) throws Exception {
        return queryTransactionReceipt(null, txHash);
    }

    @Override
    public ChainTransactionReceipt queryTransactionReceipt(Integer targetGroupId, String txHash) throws Exception {
        if (txHash == null || txHash.trim().isEmpty()) {
            return null;
        }
        try {
            Client targetClient = clientForGroup(targetGroupId);
            BcosTransactionReceipt response = targetClient.getTransactionReceipt(txHash.trim());
            TransactionReceipt receipt = response == null || response.getTransactionReceipt() == null
                    ? null : response.getTransactionReceipt().orElse(null);
            if (receipt == null) {
                return null;
            }
            return toChainReceipt(receipt, txHash.trim());
        } finally {
            com.ruoyi.system.service.blockchain.ChainInterrupts.clearIfLeaked("queryTransactionReceipt");
        }
    }

    private ChainTransactionReceipt toChainReceipt(TransactionReceipt receipt, String fallbackHash) {
        ChainTransactionReceipt out = new ChainTransactionReceipt();
        out.setTxHash(receipt.getTransactionHash() != null ? receipt.getTransactionHash() : fallbackHash);
        out.setStatus(receipt.getStatus());
        out.setTo(receipt.getTo());
        out.setFrom(receipt.getFrom());
        out.setBlockNumber(receipt.getBlockNumber());
        return out;
    }

    private EvidenceOnChainReceipt doQueryEvidence(String contractAddress, Long recordId, Integer versionNo, String contentHash) throws Exception {
        return doQueryEvidence(contractAddress, recordId, versionNo, contentHash, null);
    }

    private EvidenceOnChainReceipt doQueryEvidence(String contractAddress, Long recordId, Integer versionNo, String contentHash, Integer targetGroupId) throws Exception {
        String addr = requireAddress(contractAddress);
        Client targetClient = clientForGroup(targetGroupId);
        CryptoKeyPair targetKeyPair = keyPairForClient(targetClient, targetGroupId);
        MedicalEvidence contract = MedicalEvidence.load(addr, targetClient, targetKeyPair);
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

    /**
     * 扫描链上 EvidenceStored 事件，定位写入该 (recordId, versionNo, contentHash) 的原始交易。
     *
     * <p>只在恢复路径（{@link #queryEvidenceWithTx}）调用。扫描从链尖向回最多 {@link #txRecoveryMaxBlocks}
     * 个区块，并按存证键缓存结果，避免每次请求都从链尖扫到创世块。查不到事件时保持 txHash 为空，
     * 由上层决定不能冒充真实回执。
     */
    private void fillTxFromEvent(EvidenceOnChainReceipt out, String addr, Long recordId, int versionNo, String contentHash) {
        try {
            ensureChainClient();
        } catch (Exception e) {
            return;
        }
        fillTxFromEventWithClient(out, client, addr, recordId, versionNo, contentHash);
    }

    private void fillTxFromEventWithClient(EvidenceOnChainReceipt out, Client scanClient, String addr, Long recordId, int versionNo, String contentHash) {
        scanCached(out, scanClient, addr, recordId, versionNo, contentHash,
                txRecoveryMaxBlocks > 0 ? txRecoveryMaxBlocks : 1);
    }

    private void scanCached(EvidenceOnChainReceipt out, Client scanClient, String addr, Long recordId, int versionNo,
                            String contentHash, long maxBlocks) {
        Integer targetGroupId = groupId;
        if (scanClient != null && scanClient.getGroupId() != null) {
            targetGroupId = scanClient.getGroupId();
        }
        String cacheKey = cacheKey(targetGroupId, addr, recordId, versionNo, contentHash);
        try {
            TxLocation cached = txLocationCache.get(cacheKey);
            if (cached != null) {
                out.setTxHash(cached.txHash);
                out.setBlockNumber(cached.blockNumber);
                return;
            }
                scanEvidenceStoredEvent(out, scanClient, addr, recordId, versionNo, contentHash, cacheKey, maxBlocks);
        } catch (Exception ignored) {
            // 事件查询失败不阻断验真；txHash 留空，不能伪造回执
        }
    }

    private String cacheKey(Integer targetGroupId, String addr, Long recordId, Integer versionNo, String contentHash) {
        int gid = targetGroupId != null ? targetGroupId : (groupId != null ? groupId : 1);
        return gid + "|" + normalizeHex(addr) + "|" + recordId + "|" + versionNo + "|" + contentHash;
    }

    private void scanEvidenceStoredEvent(EvidenceOnChainReceipt out, Client scanClient, String addr,
                                         Long recordId, int versionNo, String contentHash, String cacheKey) throws Exception {
        scanEvidenceStoredEvent(out, scanClient, addr, recordId, versionNo, contentHash, cacheKey,
                txRecoveryMaxBlocks > 0 ? txRecoveryMaxBlocks : 1);
    }

    private void scanEvidenceStoredEvent(EvidenceOnChainReceipt out, Client scanClient, String addr,
                                         Long recordId, int versionNo, String contentHash, String cacheKey,
                                         long maxBlocks) throws Exception {
        Client client = scanClient;
        if (client == null) {
            return;
        }
        byte[] id = pad32(BigInteger.valueOf(recordId));
        byte[] ver = pad32(BigInteger.valueOf(versionNo));
        byte[] hashBytes = contentHash.getBytes(StandardCharsets.UTF_8);
        byte[] packed = new byte[64 + hashBytes.length];
        System.arraycopy(id, 0, packed, 0, 32);
        System.arraycopy(ver, 0, packed, 32, 32);
        System.arraycopy(hashBytes, 0, packed, 64, hashBytes.length);
        String expectedKey = normalizeHex(Keccak256.calculateHash(packed));
        String expectedAddr = normalizeHex(addr);
        String expectedRecordIdTopic = normalizeHex(Numeric.toHexString(pad32(BigInteger.valueOf(recordId))));
        String expectedVersionTopic = normalizeHex(Numeric.toHexString(pad32(BigInteger.valueOf(versionNo))));
        String expectedSigTopic = normalizeHex(Keccak256.calculateHash(
                "EvidenceStored(bytes32,uint256,uint256,string,address)".getBytes(StandardCharsets.UTF_8)));

        BigInteger latest = client.getBlockNumber().getBlockNumber();
        if (latest == null) {
            return;
        }
        long tip = latest.longValue();
        long lowest = Math.max(0L, tip - maxBlocks + 1);
        for (long bn = tip; bn >= lowest; bn--) {
            BcosBlock block = client.getBlockByNumber(BigInteger.valueOf(bn), false);
            if (block == null || block.getBlock() == null || block.getBlock().getTransactions() == null) {
                continue;
            }
            for (BcosBlock.TransactionResult<?> tr : block.getBlock().getTransactions()) {
                Object v = tr.get();
                String txHash = v instanceof String ? (String) v : (v == null ? null : v.toString());
                if (txHash == null || txHash.isEmpty()) {
                    continue;
                }
                BcosTransactionReceipt response = client.getTransactionReceipt(txHash);
                TransactionReceipt receipt = response == null ? null
                        : response.getTransactionReceipt() == null ? null
                        : response.getTransactionReceipt().orElse(null);
                if (receipt == null || !isSuccessfulReceiptStatus(receipt.getStatus())) {
                    continue;
                }
                List<TransactionReceipt.Logs> logs = receipt.getLogs();
                if (logs == null) {
                    continue;
                }
                for (TransactionReceipt.Logs log : logs) {
                if (!expectedAddr.equals(normalizeHex(log.getAddress()))) {
                        continue;
                    }
                    List<String> topics = log.getTopics();
                    if (!matchesEvidenceStoredLog(topics, expectedSigTopic, expectedKey,
                            expectedRecordIdTopic, expectedVersionTopic, contentHash, log.getData())) {
                        continue;
                    }
                    String foundHash = receipt.getTransactionHash() != null ? receipt.getTransactionHash() : txHash;
                    String foundBlock = receipt.getBlockNumber() != null ? receipt.getBlockNumber()
                            : "0x" + Long.toHexString(bn);
                    TxLocation found = new TxLocation(foundHash, foundBlock);
                    txLocationCache.put(cacheKey, found);
                    out.setTxHash(found.txHash);
                    out.setBlockNumber(found.blockNumber);
                    return;
                }
            }
        }
        // #126 / #127：窗口内未命中绝不写负缓存。待上链交易可能在后续区块才落盘，重复查询必须重新扫描事件。
    }

    private static boolean matchesEvidenceStoredLog(List<String> topics, String expectedSigTopic,
                                                     String expectedKey, String expectedRecordIdTopic,
                                                     String expectedVersionTopic, String contentHash, String data) {
        // EvidenceStored(bytes32,uint256,uint256,string,address) 的完整 topic 布局：
        // [事件签名 topic0, indexed key topic1, indexed recordId topic2, indexed versionNo topic3]；非完整布局一律不算命中。
        if (topics == null || topics.size() < 4) {
            return false;
        }
        if (!expectedSigTopic.equals(normalizeHex(topics.get(0)))
                || !expectedKey.equals(normalizeHex(topics.get(1)))) {
            return false;
        }
        return expectedRecordIdTopic.equals(normalizeHex(topics.get(2)))
                && expectedVersionTopic.equals(normalizeHex(topics.get(3)))
                && dataContentHashMatches(data, contentHash);
    }

    private static boolean dataContentHashMatches(String data, String contentHash) {
        String raw = data == null ? "" : data.trim();
        if (raw.isEmpty()) {
            return false;
        }
        if (raw.startsWith("0x") || raw.startsWith("0X")) {
            raw = raw.substring(2);
        }
        try {
            @SuppressWarnings("unchecked")
            TypeReference<Type> utf8Ref = (TypeReference<Type>) (TypeReference<?>) new TypeReference<Utf8String>() {};
            @SuppressWarnings("unchecked")
            TypeReference<Type> addrRef = (TypeReference<Type>) (TypeReference<?>) new TypeReference<org.fisco.bcos.sdk.abi.datatypes.Address>() {};
            List<Type> decoded = FunctionReturnDecoder.decode(raw, Arrays.asList(utf8Ref, addrRef));
            return !decoded.isEmpty() && contentHash.equals(String.valueOf(decoded.get(0).getValue()));
        } catch (RuntimeException e) {
            return false;
        }
    }

    @Override
    public EvidenceOnChainReceipt findEvidenceTransaction(Integer targetGroupId, String contractAddress,
                                                         Long recordId, Integer versionNo, String contentHash) throws Exception {
        String addr = requireAddress(contractAddress);
        if (recordId == null || recordId <= 0 || versionNo == null || versionNo <= 0
                || contentHash == null || contentHash.trim().isEmpty()) {
            return null;
        }
        try {
            Client targetClient = clientForGroup(targetGroupId);
            String key = cacheKey(targetGroupId, addr, recordId, versionNo, contentHash);
            TxLocation cached = txLocationCache.get(key);
            EvidenceOnChainReceipt out = new EvidenceOnChainReceipt();
            out.setContractAddress(addr);
            out.setStatus("EVIDENCED");
            if (cached != null) {
                out.setTxHash(cached.txHash);
                out.setBlockNumber(cached.blockNumber);
                return out;
            }
            scanEvidenceStoredEvent(out, targetClient, addr, recordId, versionNo, contentHash, key,
                    historicalRecoveryMaxBlocks > 0 ? historicalRecoveryMaxBlocks : 1);
            return out.getTxHash() == null ? null : out;
        } finally {
            com.ruoyi.system.service.blockchain.ChainInterrupts.clearIfLeaked("findEvidenceTransaction");
        }
    }

    private byte[] pad32(BigInteger value) {
        byte[] raw = value.toByteArray();
        byte[] out = new byte[32];
        if (raw.length >= 32) {
            System.arraycopy(raw, raw.length - 32, out, 0, 32);
        } else {
            System.arraycopy(raw, 0, out, 32 - raw.length, raw.length);
        }
        return out;
    }

    private static String normalizeHex(String value) {
        if (value == null) {
            return "";
        }
        String s = value.trim().toLowerCase();
        return s.startsWith("0x") ? s.substring(2) : s;
    }

    private String requireAddress() {
        return requireAddress(evidenceContractAddress);
    }

    private String requireAddress(String address) {
        if (address == null || address.trim().isEmpty()) {
            throw new IllegalStateException("fisco.contractAddress.evidence 未配置，请先部署 Evidence 合约并配置地址");
        }
        return address.trim();
    }

    private Long resolveBlockTimestamp(String blockNumber) {
        return resolveBlockTimestamp(blockNumber, null);
    }

    private Long resolveBlockTimestamp(String blockNumber, Client targetClient) {
        if (blockNumber == null || blockNumber.trim().isEmpty()) {
            return null;
        }
        try {
            Client c = targetClient != null ? targetClient : client;
            if (c == null) {
                ensureChainClient();
                c = client;
            }
            String rawNumber = blockNumber.trim();
            BigInteger bn = rawNumber.startsWith("0x")
                    ? new BigInteger(rawNumber.substring(2), 16) : new BigInteger(rawNumber);
            BcosBlock block = c.getBlockByNumber(bn, false);
            if (block == null || block.getBlock() == null || block.getBlock().getTimestamp() == null) {
                return null;
            }
            String ts = block.getBlock().getTimestamp().trim();
            BigInteger v = ts.startsWith("0x") ? new BigInteger(ts.substring(2), 16) : new BigInteger(ts);
            // FISCO returns ms timestamp
            long l = v.longValue();
            return l > 10_000_000_000L ? l / 1000L : l;
        } catch (Exception ignored) {
            // 节点不可用或返回异常数据时保留空值，由上层区分“未知链上时间”而非伪造本机时间。
            return null;
        }
    }

    @Override
    public EvidenceOnChainReceipt storeEvidenceAt(String contractAddress, EvidenceStoreCommand command) throws Exception {
        try {
            return doStoreEvidence(contractAddress, command, null);
        } finally {
            com.ruoyi.system.service.blockchain.ChainInterrupts.clearIfLeaked("storeEvidenceAt");
        }
    }

    @Override
    public EvidenceOnChainReceipt storeEvidenceAt(Integer targetGroupId, String contractAddress, EvidenceStoreCommand command) throws Exception {
        try {
            return doStoreEvidence(contractAddress, command, targetGroupId);
        } finally {
            com.ruoyi.system.service.blockchain.ChainInterrupts.clearIfLeaked("storeEvidenceAt");
        }
    }

    @Override
    public EvidenceOnChainReceipt queryEvidenceAt(Integer targetGroupId, String contractAddress, Long recordId, Integer versionNo, String contentHash) throws Exception {
        try {
            return doQueryEvidence(contractAddress, recordId, versionNo, contentHash, targetGroupId);
        } finally {
            com.ruoyi.system.service.blockchain.ChainInterrupts.clearIfLeaked("queryEvidenceAt");
        }
    }

    @Override
    public EvidenceOnChainReceipt queryEvidenceWithTxAt(Integer targetGroupId, String contractAddress, Long recordId, Integer versionNo, String contentHash) throws Exception {
        try {
            String addr = requireAddress(contractAddress);
            EvidenceOnChainReceipt out = doQueryEvidence(addr, recordId, versionNo, contentHash, targetGroupId);
            if (out != null && "EVIDENCED".equals(out.getStatus())) {
                Client targetClient = clientForGroup(targetGroupId);
                fillTxFromEventWithClient(out, targetClient, addr, recordId,
                        versionNo == null ? 1 : versionNo, nvl(contentHash));
            }
            return out;
        } finally {
            com.ruoyi.system.service.blockchain.ChainInterrupts.clearIfLeaked("queryEvidenceWithTx");
        }
    }

    private void fillTxFromEventOnClient(EvidenceOnChainReceipt out, Client targetClient, String addr, Long recordId, int versionNo, String contentHash) {
        if (targetClient == null) {
            return;
        }
        fillTxFromEventWithClient(out, targetClient, addr, recordId, versionNo, contentHash);
    }

    private static boolean isSuccessfulReceiptStatus(String status) {
        if (status == null) {
            return false;
        }
        String normalized = status.trim();
        try {
            if (normalized.startsWith("0x") || normalized.startsWith("0X")) {
                String hex = normalized.substring(2);
                return !hex.isEmpty() && hex.matches("[0-9a-fA-F]+") && new java.math.BigInteger(hex, 16).signum() == 0;
            }
            return normalized.matches("[0-9]+") && new java.math.BigInteger(normalized).signum() == 0;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private String nvl(String s) {
        return s == null ? "" : s;
    }
}
