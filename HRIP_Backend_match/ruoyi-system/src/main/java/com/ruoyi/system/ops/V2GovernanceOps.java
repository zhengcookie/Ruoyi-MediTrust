package com.ruoyi.system.ops;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import org.fisco.bcos.sdk.abi.datatypes.generated.tuples.generated.Tuple2;
import org.fisco.bcos.sdk.client.Client;
import org.fisco.bcos.sdk.crypto.hash.Keccak256;
import org.fisco.bcos.sdk.crypto.keypair.CryptoKeyPair;
import org.fisco.bcos.sdk.model.TransactionReceipt;
import org.fisco.bcos.sdk.transaction.codec.decode.RevertMessageParser;

import com.ruoyi.system.contract.MedicalEvidenceV2;
import com.ruoyi.system.service.blockchain.HotAccountPem;

/**
 * #129：V2 部署后的 owner-only 治理动作（白名单 / 医生公钥登记 / 吊销），全部幂等且可重复执行。
 *
 * <p>owner 私钥只在本运维进程里使用（来自 FISCO_OWNER_PRIVATE_KEY 环境变量或演练中内存生成），
 * 绝不写入应用配置、不落盘、不打印。后端运行时只需要受限热账户（submitters 白名单成员）。
 */
public final class V2GovernanceOps {

    private V2GovernanceOps() {
    }

    /** 一次 applyGovernance 的审计结果（只含地址 / 交易哈希 / 计数，不含私钥）。 */
    public static final class ApplyResult {
        public String contractAddress;
        public String hotAddress;
        public boolean submitterAlreadyAllowed;
        public String addSubmitterTxHash;
        public int doctorKeysTotal;
        public int doctorKeysAlreadyRegistered;
        public int doctorKeysRegisteredNow;
        public List<String> registerDoctorTxHashes = new ArrayList<String>();
    }

    public static String normalizeAddress(String address) {
        if (address == null) {
            return null;
        }
        String s = address.trim().toLowerCase(Locale.ROOT);
        if (s.isEmpty()) {
            return null;
        }
        return s.startsWith("0x") ? s : ("0x" + s);
    }

    public static String normalizeHex(String raw) {
        if (raw == null) {
            return null;
        }
        String s = raw.trim().toLowerCase(Locale.ROOT);
        if (s.startsWith("0x")) {
            s = s.substring(2);
        }
        return s;
    }

    /** 交易成功判定：FISCO 回执 status 0x0 / 0 为成功。 */
    public static boolean isSuccessful(TransactionReceipt receipt) {
        if (receipt == null || receipt.getStatus() == null) {
            return false;
        }
        String s = receipt.getStatus().trim().toLowerCase(Locale.ROOT);
        return "0x0".equals(s) || "0".equals(s);
    }

    /** 失败时抛出带 revert 原因与交易哈希的异常（不含任何私钥）。 */
    public static void requireSuccess(TransactionReceipt receipt, String operation) {
        if (isSuccessful(receipt)) {
            return;
        }
        String status = receipt == null ? null : receipt.getStatus();
        String reason = null;
        if (receipt != null) {
            try {
                Tuple2<Boolean, String> resolved = RevertMessageParser.tryResolveRevertMessage(receipt);
                if (resolved != null && Boolean.TRUE.equals(resolved.getValue1())) {
                    reason = resolved.getValue2();
                }
            } catch (RuntimeException ignored) {
                // 回执可能没有 revert 数据；下面退回 message
            }
            if (reason == null) {
                reason = receipt.getMessage();
            }
        }
        throw new IllegalStateException(operation + " 交易失败 status=" + status + " revert=" + reason
                + (receipt == null ? "" : " tx=" + receipt.getTransactionHash()));
    }

    /**
     * 校验医生公钥：非空、UTF-8 长度 1..256（合约 _requireValidPubKey 同口径），且必须是可解析的 X.509 EC 公钥
     * （与 DoctorSignatureService.verify 使用同一 KeyFactory/EC 口径）。
     */
    public static void validateDoctorPubKey(String pubKey) {
        if (pubKey == null || pubKey.trim().isEmpty()) {
            throw new IllegalArgumentException("医生公钥为空");
        }
        int byteLen = pubKey.getBytes(StandardCharsets.UTF_8).length;
        if (byteLen > 256) {
            throw new IllegalArgumentException("医生公钥长度超过 256 字节（合约上限）: " + byteLen);
        }
        try {
            byte[] der = Base64.getDecoder().decode(pubKey.trim());
            KeyFactory keyFactory = KeyFactory.getInstance("EC");
            PublicKey parsed = keyFactory.generatePublic(new X509EncodedKeySpec(der));
            if (!"EC".equalsIgnoreCase(parsed.getAlgorithm())) {
                throw new IllegalArgumentException("不是 EC 公钥: " + parsed.getAlgorithm());
            }
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException("医生公钥不是合法的 Base64 X.509 EC 公钥: " + e.getClass().getSimpleName());
        }
    }

    /** 从多行文本（每行一个 Base64 公钥，# 开头为注释）解析、去重并校验医生公钥列表。 */
    public static List<String> parseDoctorKeyLines(List<String> lines) {
        Set<String> keys = new LinkedHashSet<String>();
        for (String raw : lines) {
            if (raw == null) {
                continue;
            }
            String line = raw.trim();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            validateDoctorPubKey(line);
            keys.add(line);
        }
        return new ArrayList<String>(keys);
    }

    /** 计算链上运行时字节码的 keccak256（code_hash 口径）：0x + 64 hex，小写。 */
    public static String runtimeCodeHash(String runtimeCodeHex) {
        if (runtimeCodeHex == null) {
            throw new IllegalArgumentException("链上字节码为空");
        }
        String hex = normalizeHex(runtimeCodeHex);
        if (hex.isEmpty()) {
            throw new IllegalArgumentException("链上字节码为空");
        }
        if ((hex.length() & 1) == 1) {
            throw new IllegalArgumentException("链上字节码 hex 长度不是偶数");
        }
        byte[] bytes = new byte[hex.length() / 2];
        for (int i = 0; i < bytes.length; i++) {
            int hi = Character.digit(hex.charAt(i * 2), 16);
            int lo = Character.digit(hex.charAt(i * 2 + 1), 16);
            if (hi < 0 || lo < 0) {
                throw new IllegalArgumentException("链上字节码不是合法 hex");
            }
            bytes[i] = (byte) ((hi << 4) | lo);
        }
        return "0x" + Keccak256.calculateHash(bytes).toLowerCase(Locale.ROOT);
    }

    /**
     * 幂等执行 V2 治理：拒绝旧泄露地址在 submitters 中；把热账户加入 submitters；逐条登记医生公钥（已登记则跳过）。
     * 必须先确认 ownerKey 地址 == 合约 owner()，避免用错密钥产生一串必然失败的回执。
     */
    public static ApplyResult applyGovernance(Client client, CryptoKeyPair ownerKey, String contractAddress,
                                              String hotAccountAddress, List<String> doctorPubKeys) throws Exception {
        String contract = normalizeAddress(contractAddress);
        String hot = normalizeAddress(hotAccountAddress);
        if (contract == null || !contract.matches("0x[0-9a-f]{40}")) {
            throw new IllegalArgumentException("V2 合约地址不合法: " + contractAddress);
        }
        if (hot == null || !hot.matches("0x[0-9a-f]{40}") || "0x0000000000000000000000000000000000000000".equals(hot)) {
            throw new IllegalArgumentException("热账户地址不合法: " + hotAccountAddress);
        }
        HotAccountPem.requireNotLeakedAddress(hot, "V2 submitter（热账户）");
        MedicalEvidenceV2 v2 = MedicalEvidenceV2.load(contract, client, ownerKey);
        String owner = normalizeAddress(v2.owner());
        if (owner == null || !owner.equals(normalizeAddress(ownerKey.getAddress()))) {
            throw new IllegalStateException("当前 owner 私钥地址 " + normalizeAddress(ownerKey.getAddress())
                    + " 不是 V2 owner（" + owner + "），拒绝治理操作");
        }
        // 硬约束：历史泄露地址绝不允许出现在 V2 submitters 白名单
        for (String leaked : HotAccountPem.LEGACY_LEAKED_ADDRESSES) {
            Boolean allowed = v2.submitters(leaked);
            if (Boolean.TRUE.equals(allowed)) {
                throw new IllegalStateException("检测到已泄露旧地址出现在 V2 submitters 白名单中，拒绝继续: " + leaked);
            }
        }
        ApplyResult result = new ApplyResult();
        result.contractAddress = contract;
        result.hotAddress = hot;
        if (Boolean.TRUE.equals(v2.submitters(hot))) {
            result.submitterAlreadyAllowed = true;
        } else {
            TransactionReceipt receipt = v2.addSubmitter(hot);
            requireSuccess(receipt, "addSubmitter(" + hot + ")");
            result.addSubmitterTxHash = receipt.getTransactionHash();
        }
        List<String> keys = doctorPubKeys == null ? new ArrayList<String>() : doctorPubKeys;
        for (String key : keys) {
            validateDoctorPubKey(key);
            result.doctorKeysTotal++;
            if (Boolean.TRUE.equals(v2.isDoctorKeyRegistered(key))) {
                result.doctorKeysAlreadyRegistered++;
                continue;
            }
            TransactionReceipt receipt = v2.registerDoctorKey(key);
            requireSuccess(receipt, "registerDoctorKey");
            result.doctorKeysRegisteredNow++;
            result.registerDoctorTxHashes.add(receipt.getTransactionHash());
        }
        return result;
    }

    /** 幂等吊销医生公钥：已不在白名单时直接返回 null（无需发交易）。 */
    public static String revokeDoctorKey(Client client, CryptoKeyPair ownerKey, String contractAddress, String pubKey) throws Exception {
        validateDoctorPubKey(pubKey);
        MedicalEvidenceV2 v2 = MedicalEvidenceV2.load(normalizeAddress(contractAddress), client, ownerKey);
        if (!Boolean.TRUE.equals(v2.isDoctorKeyRegistered(pubKey))) {
            return null;
        }
        TransactionReceipt receipt = v2.revokeDoctorKey(pubKey);
        requireSuccess(receipt, "revokeDoctorKey");
        return receipt.getTransactionHash();
    }

    /** 校验 owner 私钥 hex（64 位，可带 0x）并派生 CryptoKeyPair；不打印/不落盘。 */
    public static CryptoKeyPair ownerKeyPairFromHex(String hex, org.fisco.bcos.sdk.crypto.CryptoSuite suite) {
        String normalized = normalizeHex(hex);
        if (normalized == null || !normalized.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("FISCO_OWNER_PRIVATE_KEY 必须是 64 位 hex 私钥（可带 0x 前缀）");
        }
        if (new BigInteger(normalized, 16).signum() <= 0) {
            throw new IllegalArgumentException("FISCO_OWNER_PRIVATE_KEY 不能为 0");
        }
        CryptoKeyPair kp = suite.createKeyPair(normalized);
        if (kp == null || kp.getAddress() == null) {
            throw new IllegalArgumentException("FISCO_OWNER_PRIVATE_KEY 无法派生地址");
        }
        HotAccountPem.requireNotLeakedAddress(kp.getAddress(), "V2 owner");
        return kp;
    }
}
