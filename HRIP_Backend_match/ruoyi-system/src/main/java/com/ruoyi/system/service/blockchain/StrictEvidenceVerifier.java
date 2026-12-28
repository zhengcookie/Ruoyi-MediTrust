package com.ruoyi.system.service.blockchain;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import com.ruoyi.system.domain.MedicalRecord;
import com.ruoyi.system.domain.MedicalRecordEvidence;
import com.ruoyi.system.domain.MedicalRecordVersion;
import com.ruoyi.system.service.DoctorSignatureService;
import com.ruoyi.system.service.MedicalRecordHasher;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.math.BigInteger;

/**
 * 严格验真判定器（#123 / ADR-0005）：只依据不可变版本快照、版本固化公钥和真实链上读数做结论。
 *
 * <p>这里故意不接收任何开关或请求参数：每一条规则都必须执行。
 * 网络异常只能得出 CHAIN_UNAVAILABLE（trusted=false）；明确的数据或回执不一致才得出 MISMATCH。
 * 不跨 hash 字段挑非空值兜底，也不在链上签名为空时跳过比对。
 */
@Service
public class StrictEvidenceVerifier {
    public static final String STATUS_TRUSTED = "TRUSTED";
    public static final String STATUS_MISMATCH = "MISMATCH";
    public static final String STATUS_CHAIN_UNAVAILABLE = "CHAIN_UNAVAILABLE";

    private final BlockchainEvidenceGateway gateway;
    private final DoctorSignatureService signatureService;
    private final EvidenceReceiptProjection receiptProjection;
    private final Integer defaultGroupId;

    @Autowired
    public StrictEvidenceVerifier(BlockchainEvidenceGateway gateway, DoctorSignatureService signatureService,
                                  EvidenceReceiptProjection receiptProjection,
                                  @Value("${fisco.groupId:1}") Integer defaultGroupId) {
        this.gateway = gateway;
        this.signatureService = signatureService;
        this.receiptProjection = receiptProjection != null ? receiptProjection : new EvidenceReceiptProjection();
        this.defaultGroupId = defaultGroupId != null ? defaultGroupId : Integer.valueOf(1);
    }

    public JSONObject verify(MedicalRecord record, MedicalRecordVersion version, MedicalRecordEvidence ev, int canonicalVersion) {
        JSONObject out = new JSONObject();
        JSONArray reasons = new JSONArray();
        String snapshotHash = null;
        boolean hashMatch;

        String versionHash = nonBlank(version.getContentHash());
        if (versionHash == null) {
            add(reasons, "VERSION_HASH_MISSING");
        }
        if (!hasText(version.getSnapshot())) {
            add(reasons, "SNAPSHOT_MISSING");
        } else {
            try {
                snapshotHash = MedicalRecordHasher.hashSnapshot(version.getSnapshot(), canonicalVersion);
            } catch (RuntimeException e) {
                add(reasons, "SNAPSHOT_INVALID");
            }
        }
        if (snapshotHash != null && versionHash != null && !snapshotHash.equals(versionHash)) {
            add(reasons, "VERSION_HASH_MISMATCH");
        }
        hashMatch = snapshotHash != null && versionHash != null && snapshotHash.equals(versionHash);

        // #118 US7：仅当主表就是待验版本时才比对主表正文/哈希；病历升版后旧版本凭自身快照独立验真。
        boolean currentRecordVersion = record.getVersionNo() == null || version.getVersionNo() == null
                || record.getVersionNo().equals(version.getVersionNo());
        if (currentRecordVersion) {
            String liveHash = null;
            try {
                liveHash = MedicalRecordHasher.hash(record, canonicalVersion);
            } catch (RuntimeException e) {
                add(reasons, "RECORD_HASH_UNAVAILABLE");
            }
            if (versionHash != null && liveHash != null && !versionHash.equals(liveHash)) {
                add(reasons, "RECORD_CONTENT_MISMATCH");
                hashMatch = false;
            } else if (versionHash != null && liveHash == null) {
                hashMatch = false;
            }
            String recordHash = nonBlank(record.getContentHash());
            if (recordHash == null) {
                add(reasons, "RECORD_HASH_MISSING");
                hashMatch = false;
            } else if (versionHash != null && !recordHash.equals(versionHash)) {
                add(reasons, "RECORD_HASH_MISMATCH");
                hashMatch = false;
            }
        }
        if (ev != null) {
            String evHash = nonBlank(ev.getContentHash());
            if (evHash == null) {
                add(reasons, "EVIDENCE_HASH_MISSING");
                hashMatch = false;
            } else if (versionHash != null && !evHash.equals(versionHash)) {
                add(reasons, "EVIDENCE_HASH_MISMATCH");
                hashMatch = false;
            }
        }

        // 验签公钥只信版本固化快照，不读医生档案最新公钥或证据行里的冗余公钥。
        // 签名优先读版本；版本签名缺失时才读本地证据副本（非空且两者不同仍直接判冲突，不挑一个碰运气）。
        String pubKey = nonBlank(version.getSignerPubKey());
        String versionSig = nonBlank(version.getDoctorSignature());
        String evidenceSig = ev != null ? nonBlank(ev.getDoctorSignature()) : null;
        String localSignature = versionSig != null ? versionSig : evidenceSig;
        if (pubKey == null) add(reasons, "SIGNER_PUBKEY_MISSING");
        if (localSignature == null) add(reasons, "SIGNATURE_MISSING");
        boolean signatureConflict = versionSig != null && evidenceSig != null && !versionSig.equals(evidenceSig);
        if (signatureConflict) add(reasons, "SIGNATURE_CONFLICT");
        if (localSignature != null && snapshotHash == null) add(reasons, "SIGNATURE_MESSAGE_UNAVAILABLE");
        boolean signatureValid = false;
        if (pubKey != null && localSignature != null && !signatureConflict && snapshotHash != null) {
            try {
                signatureValid = signatureService.verify(snapshotHash, localSignature, pubKey);
            } catch (RuntimeException e) {
                signatureValid = false;
            }
        }
        if (!signatureValid) add(reasons, "SIGNATURE_INVALID");

        String anchorAddress = ContractRegistryService.anchorAddressOf(ev);
        String chainError = null;
        boolean networkFailure = false;
        EvidenceOnChainReceipt onChain = null;
        boolean chainReceipt = false;
        boolean pubKeyChainMatch = false;
        if (anchorAddress == null) {
            add(reasons, "CHAIN_ANCHOR_MISSING");
        } else if (versionHash != null) {
            try {
                onChain = gateway.queryEvidenceAt(ContractRegistryService.groupIdOf(ev, defaultGroupId),
                        anchorAddress, record.getId(), version.getVersionNo(), versionHash);
            } catch (Exception e) {
                networkFailure = true;
                chainError = errorText(e);
                add(reasons, STATUS_CHAIN_UNAVAILABLE);
            }
        }
        if (onChain != null) {
            if (!MedicalRecordEvidence.STATUS_EVIDENCED.equals(onChain.getStatus())) {
                add(reasons, "CHAIN_EVIDENCE_NOT_FOUND");
            } else {
                String chainHash = nonBlank(onChain.getContentHash());
                boolean chainHashOk = chainHash != null && versionHash != null && chainHash.equals(versionHash);
                if (chainHash == null) add(reasons, "CHAIN_HASH_EMPTY");
                else if (!chainHashOk) add(reasons, "CHAIN_HASH_MISMATCH");

                String chainSig = nonBlank(onChain.getDoctorSignature());
                boolean chainSigOk = chainSig != null && localSignature != null && chainSig.equals(localSignature);
                if (chainSig == null) add(reasons, "CHAIN_SIGNATURE_EMPTY");
                else if (!chainSigOk && localSignature != null) add(reasons, "CHAIN_SIGNATURE_MISMATCH");

                String chainPubKey = nonBlank(onChain.getSignerPubKey());
                pubKeyChainMatch = chainPubKey != null && pubKey != null && chainPubKey.equals(pubKey);
                boolean chainPubKeyOk = pubKeyChainMatch;
                if (chainPubKey == null) add(reasons, "CHAIN_PUBKEY_EMPTY");
                else if (!pubKeyChainMatch && pubKey != null) add(reasons, "CHAIN_PUBKEY_MISMATCH");
                chainReceipt = chainHashOk && chainSigOk && chainPubKeyOk;
            }
        } else if (anchorAddress != null && versionHash != null && !networkFailure) {
            add(reasons, "CHAIN_EVIDENCE_NOT_FOUND");
        }

        boolean txReceiptVerified = false;
        String txHash = ev != null ? nonBlank(ev.getTxHash()) : null;
        if (txHash == null) {
            add(reasons, "TX_HASH_MISSING");
        } else if (!txHash.matches("^0x[0-9a-fA-F]{64}$")) {
            add(reasons, "TX_HASH_INVALID");
        } else {
            try {
                ChainTransactionReceipt receipt = gateway.queryTransactionReceipt(
                        ContractRegistryService.groupIdOf(ev, defaultGroupId), txHash);
                if (receipt == null) {
                    add(reasons, "TX_RECEIPT_MISSING");
                } else {
                    boolean statusOk = checkReceiptStatus(receipt.getStatus(), reasons);
                    boolean toOk = sameAddress(receipt.getTo(), anchorAddress);
                    if (!toOk) add(reasons, "TX_RECEIPT_TO_MISMATCH");
                    boolean blockOk = sameBlock(receipt.getBlockNumber(), ev != null ? ev.getBlockNumber() : null);
                    if (!blockOk) add(reasons, "TX_RECEIPT_BLOCK_MISMATCH");
                    txReceiptVerified = statusOk && toOk && blockOk;
                }
            } catch (Exception e) {
                networkFailure = true;
                chainError = chainError == null ? errorText(e) : chainError + "; " + errorText(e);
                add(reasons, STATUS_CHAIN_UNAVAILABLE);
            }
        }

        boolean trusted = hashMatch && signatureValid && chainReceipt && pubKeyChainMatch && txReceiptVerified && reasons.isEmpty();
        String verificationStatus;
        if (trusted) {
            verificationStatus = STATUS_TRUSTED;
        } else if (networkFailure && onlyNetworkFailure(reasons)) {
            verificationStatus = STATUS_CHAIN_UNAVAILABLE;
        } else {
            verificationStatus = STATUS_MISMATCH;
        }

        out.put("code", Integer.valueOf(200));
        out.put("recordId", record.getId());
        out.put("versionNo", version.getVersionNo());
        out.put("canonicalVersion", canonicalVersion);
        out.put("templateVersion", record.getTemplateVersion());
        out.put("status", record.getStatus());
        out.put("contentHash", versionHash != null ? versionHash : snapshotHash);
        out.put("recomputedHash", snapshotHash);
        out.put("hashMatch", hashMatch);
        out.put("signerPubKey", version.getSignerPubKey());
        out.put("signerPubKeyFixed", hasText(version.getSignerPubKey()));
        out.put("signatureValid", signatureValid);
        out.put("chainReceipt", chainReceipt);
        out.put("pubKeyChainMatch", pubKeyChainMatch);
        out.put("txReceiptVerified", txReceiptVerified);
        out.put("verificationStatus", verificationStatus);
        out.put("reasonCodes", reasons);
        out.put("trusted", Boolean.valueOf(trusted));
        receiptProjection.applyVerifyProjection(out, ev);
        if (onChain != null) {
            out.put("chainEvidenceTime", onChain.getEvidenceTime());
            out.put("chainContractAddress", onChain.getContractAddress());
            out.put("chainStatus", onChain.getStatus());
        }
        if (anchorAddress != null) {
            out.put("anchorContractAddress", anchorAddress);
            out.put("groupId", ContractRegistryService.groupIdOf(ev, defaultGroupId));
        }
        if (chainError != null) out.put("chainError", chainError);
        return out;
    }

    private static boolean checkReceiptStatus(String raw, JSONArray reasons) {
        if (!hasText(raw)) {
            add(reasons, "TX_RECEIPT_STATUS_MISSING");
            return false;
        }
        String s = raw.trim();
        if (s.startsWith("0x") || s.startsWith("0X")) s = s.substring(2);
        if (s.isEmpty() || !s.matches("[0-9a-fA-F]+")) {
            add(reasons, "TX_RECEIPT_STATUS_INVALID");
            return false;
        }
        if (new BigInteger(s, 16).signum() != 0) {
            add(reasons, "TX_RECEIPT_FAILED");
            return false;
        }
        return true;
    }

    private static boolean sameAddress(String a, String b) {
        String x = normalizeAddress(a);
        String y = normalizeAddress(b);
        return x != null && y != null && x.equals(y);
    }

    private static String normalizeAddress(String a) {
        if (!hasText(a)) return null;
        String s = a.trim();
        if (s.startsWith("0x") || s.startsWith("0X")) s = s.substring(2);
        return s.isEmpty() ? null : s.toLowerCase();
    }

    private static boolean sameBlock(String a, String b) {
        BigInteger x = parseQuantity(a);
        BigInteger y = parseQuantity(b);
        return x != null && y != null && x.equals(y);
    }

    private static BigInteger parseQuantity(String raw) {
        if (!hasText(raw)) return null;
        String s = raw.trim();
        try {
            if (s.startsWith("0x") || s.startsWith("0X")) {
                String hex = s.substring(2);
                return hex.matches("[0-9a-fA-F]+") ? new BigInteger(hex, 16) : null;
            }
            return s.matches("[0-9]+") ? new BigInteger(s, 10) : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static boolean onlyNetworkFailure(JSONArray reasons) {
        for (int i = 0; i < reasons.size(); i++) {
            if (!STATUS_CHAIN_UNAVAILABLE.equals(String.valueOf(reasons.get(i)))) return false;
        }
        return true;
    }

    private static void add(JSONArray reasons, String code) {
        if (!reasons.contains(code)) reasons.add(code);
    }

    private static boolean hasText(String s) {
        return s != null && !s.trim().isEmpty();
    }

    private static String nonBlank(String s) {
        return hasText(s) ? s : null;
    }

    private static String errorText(Exception e) {
        String msg = e.getMessage();
        return msg != null && !msg.trim().isEmpty() ? msg : e.getClass().getSimpleName();
    }
}
