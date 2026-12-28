package com.ruoyi.system.service.blockchain;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import com.ruoyi.system.domain.MedicalActor;
import com.ruoyi.system.domain.MedicalRecord;
import com.ruoyi.system.domain.MedicalRecordEvidence;
import com.ruoyi.system.domain.MedicalRecordVersion;
import com.ruoyi.system.mapper.MedicalRecordEvidenceMapper;
import com.ruoyi.system.mapper.MedicalRecordMapper;
import com.ruoyi.system.mapper.MedicalRecordVersionMapper;
import com.ruoyi.system.service.MedicalActorResolver;
import com.ruoyi.system.service.MedicalAuditService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;

/**
 * #127 T09：存量 EVIDENCED 数据三摞体检与「仅缺回执」原始交易补登。
 *
 * <p>三摞互斥且穷尽全部 EVIDENCED 行：
 * <ul>
 *   <li>{@link #CATEGORY_HEALTHY}：链上哈希/签名/公钥非空且与本地一致、本地哈希与签名有效、交易回执核验通过，不改动；</li>
 *   <li>{@link #CATEGORY_MISSING_RECEIPT_ONLY}：链上锚定本身干净有效、本地签署事实有效，仅本地回执（tx_hash / 区块高度）缺失、格式不合规或未通过核验；</li>
 *   <li>{@link #CATEGORY_ANCHOR_INVALID}：链上空签名抢占、链上哈希/签名/公钥不一致、本地签署事实损坏，或本地回执指向异常交易。</li>
 * </ul>
 * <p>链节点不可达时不作可信或锚定损坏结论（ADR-0005 三态不混淆）：归入暂态 {@link #CATEGORY_CHAIN_UNAVAILABLE}（单列计数、不混入锚定异常，禁止补登，链恢复后重新体检）。
 *
 * <p>体检与补登全程只读链（{@code queryEvidenceAt} / {@code findEvidenceTransaction} / {@code queryTransactionReceipt}），
 * 绝不调用任何 store / 写合约方法。补登只写回原交易哈希与区块高度，并发更新由乐观条件 UPDATE 兜底。
 */
@Service
public class EvidenceHealthCheckService {

    public static final String CATEGORY_HEALTHY = "HEALTHY";
    public static final String CATEGORY_MISSING_RECEIPT_ONLY = "MISSING_RECEIPT_ONLY";
    public static final String CATEGORY_ANCHOR_INVALID = "ANCHOR_INVALID";
    public static final String CATEGORY_CHAIN_UNAVAILABLE = "CHAIN_UNAVAILABLE";

    private static final int CODE_OK = 200;
    private static final int CODE_BAD_REQUEST = 400;
    private static final int CODE_FORBIDDEN = 403;
    private static final int CODE_NOT_FOUND = 404;
    private static final int CODE_CONFLICT = 409;
    private static final int CODE_SERVICE_UNAVAILABLE = 503;
    private static final String TX_HASH_PATTERN = "^0x[0-9a-fA-F]{64}$";

    private final MedicalRecordEvidenceMapper evidenceMapper;
    private final MedicalRecordMapper recordMapper;
    private final MedicalRecordVersionMapper versionMapper;
    private final MedicalActorResolver actorResolver;
    private final MedicalAuditService auditService;
    private final BlockchainEvidenceGateway gateway;
    private final StrictEvidenceVerifier strictEvidenceVerifier;

    @Value("${fisco.groupId:1}")
    private Integer defaultGroupId = 1;

    @Autowired
    public EvidenceHealthCheckService(MedicalRecordEvidenceMapper evidenceMapper,
                                      MedicalRecordMapper recordMapper,
                                      MedicalRecordVersionMapper versionMapper,
                                      MedicalActorResolver actorResolver,
                                      MedicalAuditService auditService,
                                      BlockchainEvidenceGateway gateway,
                                      StrictEvidenceVerifier strictEvidenceVerifier) {
        this.evidenceMapper = evidenceMapper;
        this.recordMapper = recordMapper;
        this.versionMapper = versionMapper;
        this.actorResolver = actorResolver;
        this.auditService = auditService;
        this.gateway = gateway;
        this.strictEvidenceVerifier = strictEvidenceVerifier;
    }

    /** 管理员只读体检：按三类分别返回数量与分页明细（category 为空时返回全部类别的分页明细）。 */
    public JSONObject checkHealth(String category, Integer pageNum, Integer pageSize) {
        JSONObject denied = requireAdmin("evidence:health:check");
        if (denied != null) {
            return denied;
        }
        String filter = category == null ? "" : category.trim().toUpperCase();
        if (!filter.isEmpty() && !isKnownCategory(filter)) {
            JSONObject bad = new JSONObject();
            bad.put("code", CODE_BAD_REQUEST);
            bad.put("msg", "未知体检分类：" + category + "，可选 HEALTHY / MISSING_RECEIPT_ONLY / ANCHOR_INVALID / CHAIN_UNAVAILABLE");
            return bad;
        }

        List<MedicalRecordEvidence> all = evidenceMapper.selectEvidencedForHealthCheck();
        List<JSONObject> classified = new ArrayList<>();
        int healthy = 0;
        int missingReceipt = 0;
        int anchorInvalid = 0;
        int chainUnavailable = 0;
        if (all != null) {
            for (MedicalRecordEvidence ev : all) {
                if (ev == null) {
                    continue;
                }
                JSONObject item = classifyRow(ev);
                String c = item.getString("category");
                if (CATEGORY_HEALTHY.equals(c)) healthy++;
                else if (CATEGORY_MISSING_RECEIPT_ONLY.equals(c)) missingReceipt++;
                else if (CATEGORY_CHAIN_UNAVAILABLE.equals(c)) chainUnavailable++;
                else anchorInvalid++;
                if (filter.isEmpty() || filter.equals(c)) {
                    classified.add(item);
                }
            }
        }

        int page = (pageNum == null || pageNum.intValue() < 1) ? 1 : pageNum.intValue();
        int size = (pageSize == null || pageSize.intValue() < 1) ? 20 : Math.min(pageSize.intValue(), 200);
        long from = (long) (page - 1) * size;
        int start = from >= classified.size() ? classified.size() : (int) from;
        int end = (int) Math.min((long) classified.size(), from + size);
        List<JSONObject> rows = new ArrayList<>(classified.subList(start, end));

        JSONObject counts = new JSONObject();
        counts.put(CATEGORY_HEALTHY, healthy);
        counts.put(CATEGORY_MISSING_RECEIPT_ONLY, missingReceipt);
        counts.put(CATEGORY_ANCHOR_INVALID, anchorInvalid);
        counts.put(CATEGORY_CHAIN_UNAVAILABLE, chainUnavailable);
        counts.put("totalEvidenced", healthy + missingReceipt + anchorInvalid + chainUnavailable);

        JSONObject out = new JSONObject();
        out.put("code", CODE_OK);
        out.put("summary", counts);
        out.put("counts", counts);
        out.put("total", classified.size());
        out.put("pageNum", page);
        out.put("pageSize", size);
        out.put("rows", rows);
        return out;
    }

    /**
     * 管理员确认后的原交易补登：只对当前仍属 MISSING_RECEIPT_ONLY 的行补写原 txHash 与 blockNumber。
     * 已具备有效真实回执的行幂等直接返回成功（alreadyFilled=true），不重复写库、不发新交易。
     */
    public JSONObject backfillOriginalReceipt(Long evidenceId, String reason) {
        JSONObject denied = requireAdmin("evidence:receipt:backfill");
        if (denied != null) {
            return denied;
        }
        if (evidenceId == null) {
            return error(CODE_BAD_REQUEST, "evidenceId 不能为空");
        }
        MedicalRecordEvidence ev = evidenceMapper.selectById(evidenceId);
        if (ev == null || !MedicalRecordEvidence.STATUS_EVIDENCED.equals(ev.getStatus())) {
            return error(CODE_NOT_FOUND, "证据记录不存在或不是 EVIDENCED 状态");
        }
        String expectedTxBefore = ev.getTxHash();
        JSONObject currentCheck = classifyRow(ev);
        String category = currentCheck.getString("category");
        if (CATEGORY_HEALTHY.equals(category)) {
            JSONObject out = baseReceiptResponse(ev, CATEGORY_HEALTHY);
            out.put("repaired", false);
            out.put("alreadyFilled", true);
            out.put("msg", "该记录已具备有效链上回执，无需补登");
            return out;
        }
        if (!CATEGORY_MISSING_RECEIPT_ONLY.equals(category)) {
            if (CATEGORY_CHAIN_UNAVAILABLE.equals(category)) {
                JSONObject unavailable = error(CODE_SERVICE_UNAVAILABLE, "链节点暂不可达，不能确认锚定状态，请稍后重新体检（未写入任何数据）");
                unavailable.put("category", category);
                unavailable.put("reasonCodes", currentCheck.getJSONArray("reasonCodes"));
                unavailable.put("repaired", false);
                return unavailable;
            }
            JSONObject out = error(CODE_CONFLICT, "该记录不属于仅缺回执（MISSING_RECEIPT_ONLY），禁止自动补登");
            out.put("category", category);
            out.put("reasonCodes", currentCheck.getJSONArray("reasonCodes"));
            return out;
        }

        String anchorAddress = ContractRegistryService.anchorAddressOf(ev);
        Integer groupId = ContractRegistryService.groupIdOf(ev, defaultGroupIdValue());
        String lookupHash = nonBlank(ev.getContentHash());
        MedicalRecordVersion version = versionMapper.selectByRecordAndVersion(ev.getRecordId(), ev.getVersionNo());
        if (version != null && nonBlank(version.getContentHash()) != null) {
            lookupHash = version.getContentHash();
        }

        EvidenceOnChainReceipt found;
        try {
            found = gateway.findEvidenceTransaction(groupId, anchorAddress, ev.getRecordId(), ev.getVersionNo(), lookupHash);
        } catch (Exception e) {
            JSONObject out = error(CODE_CONFLICT, "事件回扫失败，未写入任何数据：" + errorText(e));
            out.put("repaired", false);
            return out;
        }
        if (found == null || !isValidTxHash(found.getTxHash()) || nonBlank(found.getBlockNumber()) == null) {
            JSONObject out = error(CODE_NOT_FOUND, "未在事件回扫窗口内找到原始 EvidenceStored 交易（未缓存未命中结果，可稍后重试）");
            out.put("repaired", false);
            return out;
        }

        // 写库前再次用链上回执核实：原交易必须真实成功且目标合约等于该记录的锚定地址
        String blockNumber;
        try {
            ChainTransactionReceipt txReceipt = gateway.queryTransactionReceipt(groupId, found.getTxHash());
            if (txReceipt == null || !isZeroStatus(txReceipt.getStatus())
                    || !sameAddress(txReceipt.getTo(), anchorAddress)) {
                JSONObject out = error(CODE_CONFLICT, "回扫到的交易回执与锚定合约不匹配或执行失败，拒绝补登");
                out.put("repaired", false);
                return out;
            }
            if (!sameBlock(txReceipt.getBlockNumber(), found.getBlockNumber())) {
                JSONObject out = error(CODE_CONFLICT, "回执区块高度与事件回扫区块不一致，拒绝补登");
                out.put("repaired", false);
                return out;
            }
            String receiptBlock = normalizeQuantityString(txReceipt.getBlockNumber());
            blockNumber = receiptBlock != null ? receiptBlock : normalizeQuantityString(found.getBlockNumber());
        } catch (Exception e) {
            JSONObject out = error(CODE_CONFLICT, "原交易回执核验异常，未写入数据：" + errorText(e));
            out.put("repaired", false);
            return out;
        }

        String finalBlock = blockNumber != null ? blockNumber : found.getBlockNumber();
        int updated = evidenceMapper.backfillOriginalReceipt(ev.getId(), ev.getVersionNo(), expectedTxBefore,
                found.getTxHash(), finalBlock, anchorAddress);

        MedicalRecordEvidence after = evidenceMapper.selectById(evidenceId);
        if (updated == 0) {
            // 并发幂等：另一个请求已经补上了同一个原交易哈希
            if (after != null && found.getTxHash().equalsIgnoreCase(trimToNull(after.getTxHash()))) {
                JSONObject ok = buildPostBackfillResponse(after, false);
                ok.put("alreadyFilled", true);
                ok.put("msg", "原交易哈希已由并发请求补登，本次幂等返回");
                return ok;
            }
            JSONObject conflict = error(CODE_CONFLICT, "证据行已被并发修改，本次未覆盖，请重新体检后再试");
            conflict.put("repaired", false);
            return conflict;
        }

        MedicalActor actor = actorResolver.current();
        if (auditService != null && actor != null) {
            // 审计规范：resource 只放业务 ID，不拼自由文本或字段值
            auditService.adminWrite(actor.getMedicalRole(), actor.getRealName(), "EVIDENCE_RECEIPT_BACKFILL", String.valueOf(ev.getId()));
        }
        JSONObject out = buildPostBackfillResponse(after != null ? after : reloaded(ev, found, finalBlock, anchorAddress), true);
        out.put("msg", "已补登链上原始交易哈希与区块高度（未发送新交易）");
        return out;
    }

    JSONObject classifyRow(MedicalRecordEvidence ev) {
        JSONObject item = new JSONObject();
        item.put("evidenceId", ev.getId());
        item.put("id", ev.getId());
        item.put("recordId", ev.getRecordId());
        item.put("versionNo", ev.getVersionNo());
        item.put("contentHash", ev.getContentHash());
        item.put("txHash", ev.getTxHash());
        item.put("blockNumber", ev.getBlockNumber());
        String anchorAddress = ContractRegistryService.anchorAddressOf(ev);
        item.put("anchorContractAddress", anchorAddress);
        item.put("groupId", ContractRegistryService.groupIdOf(ev, defaultGroupIdValue()));
        item.put("evidenceStatus", ev.getStatus());

        MedicalRecord record = recordMapper.selectMedicalRecordById(ev.getRecordId());
        MedicalRecordVersion version = versionMapper.selectByRecordAndVersion(ev.getRecordId(), ev.getVersionNo());
        JSONObject strict = null;
        if (record != null && version != null) {
            int canonical = version.getCanonicalVersion() == null
                    ? MedicalRecordVersion.CANONICAL_V1 : version.getCanonicalVersion().intValue();
            try {
                strict = strictEvidenceVerifier.verify(record, version, ev, canonical);
            } catch (RuntimeException e) {
                strict = null;
            }
        }

        boolean localFactsClean = strict != null
                && strict.getBooleanValue("hashMatch")
                && strict.getBooleanValue("signatureValid");
        boolean chainAnchorClean = strict != null
                && strict.getBooleanValue("chainReceipt")
                && strict.getBooleanValue("pubKeyChainMatch");
        JSONArray reasons = new JSONArray();
        String category;
        if (strict != null && StrictEvidenceVerifier.STATUS_CHAIN_UNAVAILABLE.equals(strict.getString("verificationStatus"))) {
            category = CATEGORY_CHAIN_UNAVAILABLE;
            appendReasons(reasons, strict.getJSONArray("reasonCodes"));
        } else if (chainAnchorClean && localFactsClean) {
            boolean receiptVerified = strict.getBooleanValue("txReceiptVerified");
            JSONArray strictReasons = strict.getJSONArray("reasonCodes");
            boolean receiptPointsElsewhere = containsReason(strictReasons, "TX_RECEIPT_TO_MISMATCH")
                    || containsReason(strictReasons, "TX_RECEIPT_FAILED");
            if (receiptVerified) {
                category = CATEGORY_HEALTHY;
            } else if (receiptPointsElsewhere) {
                category = CATEGORY_ANCHOR_INVALID;
                appendReasons(reasons, strictReasons);
            } else {
                category = CATEGORY_MISSING_RECEIPT_ONLY;
                appendReasons(reasons, strictReasons);
            }
        } else {
            category = CATEGORY_ANCHOR_INVALID;
            if (strict != null) {
                appendReasons(reasons, strict.getJSONArray("reasonCodes"));
            }
            if (record == null) reasons.add("RECORD_MISSING");
            if (version == null) reasons.add("VERSION_SNAPSHOT_MISSING");
            if (reasons.isEmpty()) reasons.add("ANCHOR_INVALID");
        }

        item.put("category", category);
        item.put("repairable", CATEGORY_MISSING_RECEIPT_ONLY.equals(category));
        item.put("localFactsClean", localFactsClean);
        item.put("reanchorable", CATEGORY_ANCHOR_INVALID.equals(category) && localFactsClean);
        item.put("reasonCodes", reasons);
        if (strict != null) {
            item.put("strictVerificationStatus", strict.getString("verificationStatus"));
            item.put("chainReceipt", strict.getBoolean("chainReceipt"));
            item.put("txReceiptVerified", strict.getBoolean("txReceiptVerified"));
            item.put("pubKeyChainMatch", strict.getBoolean("pubKeyChainMatch"));
        }
        return item;
    }

    private JSONObject buildPostBackfillResponse(MedicalRecordEvidence ev, boolean repaired) {
        JSONObject base = baseReceiptResponse(ev, null);
        JSONObject fresh = classifyRow(ev);
        base.put("category", fresh.getString("category"));
        base.put("repaired", repaired);
        base.put("alreadyFilled", !repaired);
        base.put("trusted", isStrictlyTrusted(ev));
        base.put("verificationStatus", fresh.getString("strictVerificationStatus"));
        return base;
    }

    private boolean isStrictlyTrusted(MedicalRecordEvidence ev) {
        MedicalRecord record = recordMapper.selectMedicalRecordById(ev.getRecordId());
        MedicalRecordVersion version = versionMapper.selectByRecordAndVersion(ev.getRecordId(), ev.getVersionNo());
        if (record == null || version == null) return false;
        int canonical = version.getCanonicalVersion() == null
                ? MedicalRecordVersion.CANONICAL_V1 : version.getCanonicalVersion().intValue();
        JSONObject res = strictEvidenceVerifier.verify(record, version, ev, canonical);
        return res.getBooleanValue("trusted");
    }

    private static JSONObject baseReceiptResponse(MedicalRecordEvidence ev, String category) {
        JSONObject out = new JSONObject();
        out.put("code", CODE_OK);
        out.put("evidenceId", ev.getId());
        out.put("recordId", ev.getRecordId());
        out.put("versionNo", ev.getVersionNo());
        out.put("txHash", ev.getTxHash());
        out.put("blockNumber", ev.getBlockNumber());
        out.put("anchorContractAddress", ContractRegistryService.anchorAddressOf(ev));
        if (category != null) out.put("category", category);
        return out;
    }

    private static MedicalRecordEvidence reloaded(MedicalRecordEvidence before, EvidenceOnChainReceipt found,
                                                 String blockNumber, String anchorAddress) {
        before.setTxHash(found.getTxHash());
        before.setBlockNumber(blockNumber);
        if (before.getContractAddress() == null || before.getContractAddress().isBlank()
                || MedicalRecordEvidence.SEED_CONTRACT_ADDRESS.equals(before.getContractAddress())) {
            before.setContractAddress(anchorAddress);
        }
        return before;
    }

    private JSONObject requireAdmin(String action) {
        MedicalActor actor = actorResolver == null ? null : actorResolver.current();
        boolean isAdmin = actor != null && (actor.isAdmin() || actor.hasSysRole("admin"));
        if (!isAdmin) {
            if (auditService != null && actor != null) {
                auditService.accessDenied(actor.getMedicalRole(), actor.getRealName(), action);
            }
            return error(CODE_FORBIDDEN, "仅管理员可执行历史存证体检与回执补登");
        }
        return null;
    }

    private int defaultGroupIdValue() {
        return defaultGroupId != null ? defaultGroupId : 1;
    }

    private static boolean isKnownCategory(String c) {
        return CATEGORY_HEALTHY.equals(c) || CATEGORY_MISSING_RECEIPT_ONLY.equals(c)
                || CATEGORY_ANCHOR_INVALID.equals(c) || CATEGORY_CHAIN_UNAVAILABLE.equals(c);
    }

    private static boolean isValidTxHash(String txHash) {
        return txHash != null && txHash.trim().matches(TX_HASH_PATTERN);
    }

    private static boolean isZeroStatus(String raw) {
        if (raw == null || raw.trim().isEmpty()) return false;
        String s = raw.trim();
        if (s.startsWith("0x") || s.startsWith("0X")) s = s.substring(2);
        if (s.isEmpty() || !s.matches("[0-9a-fA-F]+")) return false;
        return new BigInteger(s, 16).signum() == 0;
    }

    private static boolean sameAddress(String a, String b) {
        String x = normalizeHexAddress(a);
        String y = normalizeHexAddress(b);
        return x != null && x.equals(y);
    }

    private static String normalizeHexAddress(String a) {
        String s = trimToNull(a);
        if (s == null) return null;
        if (s.startsWith("0x") || s.startsWith("0X")) s = s.substring(2);
        return s.isEmpty() ? null : s.toLowerCase();
    }

    private static boolean sameBlock(String a, String b) {
        BigInteger x = parseQuantity(a);
        BigInteger y = parseQuantity(b);
        return x != null && x.equals(y);
    }

    private static BigInteger parseQuantity(String raw) {
        String s = trimToNull(raw);
        if (s == null) return null;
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

    private static String normalizeQuantityString(String raw) {
        String s = trimToNull(raw);
        if (s == null) return null;
        try {
            if (s.startsWith("0x") || s.startsWith("0X")) {
                return String.valueOf(new BigInteger(s.substring(2), 16));
            }
            return String.valueOf(new BigInteger(s, 10));
        } catch (NumberFormatException e) {
            return s;
        }
    }

    private static void appendReasons(JSONArray target, JSONArray source) {
        if (source == null) return;
        for (int i = 0; i < source.size(); i++) {
            Object v = source.get(i);
            if (v != null && !target.contains(v)) target.add(v);
        }
    }

    private static boolean containsReason(JSONArray source, String reason) {
        return source != null && source.contains(reason);
    }

    private static String trimToNull(String s) {
        if (s == null) return null;
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }

    private static String nonBlank(String s) {
        return s != null && !s.trim().isEmpty() ? s : null;
    }

    private static String errorText(Exception e) {
        String msg = e.getMessage();
        return msg != null && !msg.trim().isEmpty() ? msg : e.getClass().getSimpleName();
    }

    private static JSONObject error(int code, String msg) {
        JSONObject out = new JSONObject();
        out.put("code", code);
        out.put("msg", msg);
        return out;
    }
}
