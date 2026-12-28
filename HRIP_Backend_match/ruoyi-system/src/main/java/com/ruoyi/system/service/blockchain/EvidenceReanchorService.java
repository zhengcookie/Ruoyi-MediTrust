package com.ruoyi.system.service.blockchain;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import com.ruoyi.system.domain.MedicalActor;
import com.ruoyi.system.domain.MedicalRecord;
import com.ruoyi.system.domain.MedicalRecordAnchorHistory;
import com.ruoyi.system.domain.MedicalRecordEvidence;
import com.ruoyi.system.domain.MedicalRecordVersion;
import com.ruoyi.system.mapper.MedicalRecordAnchorHistoryMapper;
import com.ruoyi.system.mapper.MedicalRecordEvidenceMapper;
import com.ruoyi.system.mapper.MedicalRecordMapper;
import com.ruoyi.system.mapper.MedicalRecordVersionMapper;
import com.ruoyi.system.service.EvidenceWriteLock;
import com.ruoyi.system.service.MedicalActorResolver;
import com.ruoyi.system.service.MedicalAuditService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigInteger;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * #130 管理员对 ANCHOR_INVALID 证据逐条「重锚定到当前写入合约」。
 *
 * <p>不变量：
 * <ol>
 *   <li>分类复用体检 {@link EvidenceHealthCheckService#classifyRow}：非 ANCHOR_INVALID 记录拒绝重锚定（防止直接调 API 搬走健康或仅缺回执行）；</li>
 *   <li>本地原始医生签名非空、无冲突、与哈希匹配且用版本快照公钥验签通过；否则拒绝硬搬并提示由责任医生重签；</li>
 *   <li>先写当前写入合约并回读（status=EVIDENCED、hash/sig/pubKey 一致）+ 核对交易回执（status / to / blockNumber 严格规则），链 RPC 绝不放在长事务里；</li>
 *   <li>Spring 环境下在 REQUIRES_NEW 短事务内乐观更新当前锚定指针 + 原合约/旧交易/原操作人/原时间完整归档历史锚定表；归档失败即整体回滚，绝不吞异常；</li>
 *   <li>全程仅管理员可调用，成功记 adminWrite，拒绝/失败记 recordWrite(..., false) 并返回结构化 reasonCodes。</li>
 * </ol>
 */
@Service
public class EvidenceReanchorService {

    private static final Logger log = LoggerFactory.getLogger(EvidenceReanchorService.class);

    private static final String ACTION = "EVIDENCE_RE_ANCHOR";
    private static final String SOURCE = "RE_ANCHOR";
    private static final String STATUS_SUPERSEDED = "SUPERSEDED";
    private static final long LOCK_TTL_MS = 60_000L;

    private final MedicalRecordEvidenceMapper evidenceMapper;
    private final MedicalRecordMapper recordMapper;
    private final MedicalRecordVersionMapper versionMapper;
    private final MedicalRecordAnchorHistoryMapper historyMapper;
    private final ContractRegistryService registryService;
    private final EvidenceHealthCheckService healthCheckService;
    private final MedicalActorResolver actorResolver;
    private final MedicalAuditService auditService;
    private final BlockchainEvidenceGateway gateway;
    private final StrictEvidenceVerifier strictEvidenceVerifier;

    @Autowired(required = false)
    private PlatformTransactionManager transactionManager;

    @Autowired(required = false)
    private EvidenceWriteLock evidenceWriteLock;

    @Autowired
    public EvidenceReanchorService(MedicalRecordEvidenceMapper evidenceMapper,
                                   MedicalRecordMapper recordMapper,
                                   MedicalRecordVersionMapper versionMapper,
                                   MedicalRecordAnchorHistoryMapper historyMapper,
                                   ContractRegistryService registryService,
                                   EvidenceHealthCheckService healthCheckService,
                                   MedicalActorResolver actorResolver,
                                   MedicalAuditService auditService,
                                   BlockchainEvidenceGateway gateway,
                                   StrictEvidenceVerifier strictEvidenceVerifier) {
        this.evidenceMapper = evidenceMapper;
        this.recordMapper = recordMapper;
        this.versionMapper = versionMapper;
        this.historyMapper = historyMapper;
        this.registryService = registryService;
        this.healthCheckService = healthCheckService;
        this.actorResolver = actorResolver;
        this.auditService = auditService;
        this.gateway = gateway;
        this.strictEvidenceVerifier = strictEvidenceVerifier;
    }

    public JSONObject reanchorToCurrentWrite(Long evidenceId, String reason) {
        MedicalActor actor = actorResolver == null ? null : actorResolver.current();
        if (!isAdmin(actor)) {
            if (auditService != null && actor != null) {
                auditService.accessDenied(actor.getMedicalRole(), actor.getRealName(), ACTION);
            }
            return fail(403, "仅管理员可执行重锚定操作", "ACCESS_DENIED");
        }
        if (evidenceId == null) {
            return fail(400, "evidenceId 不能为空", "INVALID_ARGUMENT");
        }
        MedicalRecordEvidence ev = evidenceMapper.selectById(evidenceId);
        if (ev == null) {
            return reject(actor, evidenceId, 404, "存证记录不存在：" + evidenceId, "EVIDENCE_NOT_FOUND");
        }
        if (!MedicalRecordEvidence.STATUS_EVIDENCED.equals(ev.getStatus())) {
            return reject(actor, evidenceId, 400, "仅已存证（EVIDENCED）记录可执行重锚定", "NOT_EVIDENCED");
        }

        MedicalRecordVersion version = versionMapper.selectByRecordAndVersion(ev.getRecordId(), ev.getVersionNo());
        MedicalRecord record = recordMapper.selectMedicalRecordById(ev.getRecordId());
        int canonical = version != null && version.getCanonicalVersion() != null
                ? version.getCanonicalVersion().intValue() : MedicalRecordVersion.CANONICAL_V1;

        // 与体检同一分类入口：确保只对 ANCHOR_INVALID 分类生效，且复用同一份 localFactsClean / strict 结果
        JSONObject classified = healthCheckService.classifyRow(ev);
        String category = classified.getString("category");
        JSONArray categoryReasons = classified.getJSONArray("reasonCodes");

        String versionSig = version != null ? nonBlank(version.getDoctorSignature()) : null;
        String evidenceSig = nonBlank(ev.getDoctorSignature());
        String localSig = versionSig != null ? versionSig : evidenceSig;
        String pubKey = version != null ? nonBlank(version.getSignerPubKey()) : null;
        boolean signatureConflict = versionSig != null && evidenceSig != null && !versionSig.equals(evidenceSig);

        ContractRegistryService.WriteTarget target = registryService.resolveWriteTarget();
        if (target == null || nonBlank(target.getAddress()) == null) {
            return reject(actor, evidenceId, 400, "当前未配置可用的写入合约目标", "WRITE_TARGET_MISSING");
        }
        String oldAnchorAddress = ContractRegistryService.anchorAddressOf(ev);
        Integer oldGroupId = ContractRegistryService.groupIdOf(ev, registryService.defaultGroupId());
        Integer targetGroupId = target.getGroupId() != null ? target.getGroupId() : registryService.defaultGroupId();
        String targetAddress = target.getAddress().trim();

        if (sameAddress(oldAnchorAddress, targetAddress)
                && StrictEvidenceVerifier.STATUS_TRUSTED.equals(classified.getString("strictVerificationStatus"))) {
            JSONObject out = new JSONObject();
            out.put("code", 200);
            out.put("reanchored", Boolean.FALSE);
            out.put("trusted", Boolean.TRUE);
            out.put("evidenceId", evidenceId);
            out.put("txHash", ev.getTxHash());
            out.put("anchorContractAddress", oldAnchorAddress);
            out.put("msg", "已锚定在当前写入合约且严格验真通过，无需重锚定");
            return out;
        }

        if (!EvidenceHealthCheckService.CATEGORY_ANCHOR_INVALID.equals(category)) {
            JSONObject out = reject(actor, evidenceId, 400,
                    "仅 ANCHOR_INVALID 分类记录可执行重锚定，当前分类为 " + category, "NOT_ANCHOR_INVALID");
            out.put("category", category);
            if (categoryReasons != null && !categoryReasons.isEmpty()) out.put("reasonCodes", categoryReasons);
            return out;
        }

        boolean localFactsClean = classified.getBooleanValue("localFactsClean");
        if (!localFactsClean || localSig == null || pubKey == null || signatureConflict) {
            JSONObject out = reject(actor, evidenceId, 400,
                    "本地原始医生签名缺失、冲突、与哈希不匹配或验签失败，已拒绝重锚定；请由责任医生重新签署后再存证",
                    "LOCAL_SIGNATURE_INVALID");
            out.put("requireResign", Boolean.TRUE);
            if (categoryReasons != null && !categoryReasons.isEmpty()) out.put("reasonCodes", categoryReasons);
            return out;
        }
        if (record == null || version == null) {
            return reject(actor, evidenceId, 400, "病历记录或版本快照缺失，无法重锚定", "SNAPSHOT_MISSING");
        }

        String lockKey = "meditrust:evidence:lock:g" + oldGroupId
                + ":r" + ev.getRecordId() + ":v" + ev.getVersionNo() + ":h" + ev.getContentHash();
        String lockHolder = UUID.randomUUID().toString();
        boolean locked = false;
        if (evidenceWriteLock != null) {
            try {
                locked = evidenceWriteLock.tryLock(lockKey, lockHolder, LOCK_TTL_MS);
            } catch (RuntimeException e) {
                return reject(actor, evidenceId, 503, "获取存证写锁失败：" + errorText(e), "LOCK_UNAVAILABLE");
            }
            if (!locked) {
                return reject(actor, evidenceId, 409, "该证据正在存证或重锚定处理中，请稍后重试", "LOCK_BUSY");
            }
        }

        try {
            EvidenceStoreCommand cmd = new EvidenceStoreCommand();
            cmd.setRecordId(ev.getRecordId());
            cmd.setVersionNo(ev.getVersionNo());
            cmd.setContentHash(ev.getContentHash());
            cmd.setDoctorSignature(localSig);
            cmd.setSignerPubKey(pubKey);
            cmd.setOperatorId(actor.getSysUserId() != null ? actor.getSysUserId() : ev.getOperatorId());

            EvidenceOnChainReceipt receipt;
            try {
                receipt = gateway.storeEvidenceAt(targetGroupId, targetAddress, cmd);
            } catch (Exception e) {
                return reject(actor, evidenceId, 502, "写入当前合约失败：" + errorText(e) + "；本地锚定指针未改动", "CHAIN_STORE_FAILED");
            }
            String txHashCheck = receipt == null ? null : nonBlank(receipt.getTxHash());
            if (receipt == null || !isTxReceiptSuccessStatus(receipt.getStatus())
                    || txHashCheck == null || !txHashCheck.matches("^0x[0-9a-fA-F]{64}$")
                    || nonBlank(receipt.getBlockNumber()) == null) {
                return reject(actor, evidenceId, 502, "合约写入未返回有效存证回执；本地锚定指针未改动", "CHAIN_RECEIPT_INVALID");
            }

            EvidenceOnChainReceipt readBack;
            try {
                readBack = gateway.queryEvidenceAt(targetGroupId, targetAddress,
                        ev.getRecordId(), ev.getVersionNo(), ev.getContentHash());
            } catch (Exception e) {
                return reject(actor, evidenceId, 502, "链上回读存证失败：" + errorText(e) + "；本地锚定指针未改动", "CHAIN_READBACK_FAILED");
            }
            if (readBack == null || !MedicalRecordEvidence.STATUS_EVIDENCED.equals(nonBlank(readBack.getStatus()))
                    || !ev.getContentHash().equals(nonBlank(readBack.getContentHash()))
                    || !localSig.equals(nonBlank(readBack.getDoctorSignature()))
                    || !pubKey.equals(nonBlank(readBack.getSignerPubKey()))) {
                return reject(actor, evidenceId, 502, "链上回读存证内容与原签署事实不一致；本地锚定指针未改动", "CHAIN_READBACK_MISMATCH");
            }

            try {
                ChainTransactionReceipt txReceipt = gateway.queryTransactionReceipt(targetGroupId, txHashCheck);
                if (txReceipt == null || !isZeroStatus(txReceipt.getStatus())
                        || !sameAddress(txReceipt.getTo(), targetAddress)
                        || !sameBlock(txReceipt.getBlockNumber(), receipt.getBlockNumber())) {
                    return reject(actor, evidenceId, 502,
                            "交易回执核验未通过（status/to/blockNumber 不匹配）；本地锚定指针未改动", "TX_RECEIPT_INVALID");
                }
            } catch (Exception e) {
                return reject(actor, evidenceId, 502, "查询交易回执异常：" + errorText(e) + "；本地锚定指针未改动", "TX_RECEIPT_QUERY_FAILED");
            }

            final String oldTxHashSnapshot = ev.getTxHash();
            final String oldBlockSnapshot = ev.getBlockNumber();
            final String newTxHash = txHashCheck;
            final String newBlock = receipt.getBlockNumber().trim();
            final Long newEvidenceTime = receipt.getEvidenceTime() != null
                    ? receipt.getEvidenceTime() : Long.valueOf(System.currentTimeMillis() / 1000L);
            final Long adminUserId = actor.getSysUserId();

            // #118：先用新锚定凭据做严格终验，通过后才在本地事务中切换指针；绝不先提交再验。
            MedicalRecordEvidence previewEv = new MedicalRecordEvidence();
            org.springframework.beans.BeanUtils.copyProperties(ev, previewEv);
            previewEv.setStatus(MedicalRecordEvidence.STATUS_EVIDENCED);
            previewEv.setContentHash(ev.getContentHash());
            previewEv.setDoctorSignature(localSig);
            previewEv.setSignerPubKey(pubKey);
            previewEv.setTxHash(newTxHash);
            previewEv.setBlockNumber(newBlock);
            previewEv.setContractAddress(targetAddress);
            previewEv.setAnchorContractAddress(targetAddress);
            previewEv.setAnchorContractId(target.getId());
            previewEv.setGroupId(targetGroupId);
            previewEv.setEvidenceTime(newEvidenceTime);
            JSONObject preStrict = strictEvidenceVerifier.verify(record, version, previewEv, canonical);
            if (preStrict == null || !Boolean.TRUE.equals(preStrict.getBooleanValue("trusted"))) {
                JSONObject out = reject(actor, evidenceId, 502,
                        "重锚定终验未通过，本地锚定指针未改动：" + (preStrict == null ? null : preStrict.getJSONArray("reasonCodes")),
                        "POST_REANCHOR_VERIFY_FAILED");
                if (preStrict != null) {
                    out.put("verificationStatus", preStrict.getString("verificationStatus"));
                }
                return out;
            }

            try {
                inShortTransaction(() -> {
                    int updated = evidenceMapper.reanchorEvidence(ev.getId(), ev.getVersionNo(), oldTxHashSnapshot,
                            newTxHash, newBlock, targetAddress, target.getId(), targetAddress, targetGroupId, newEvidenceTime);
                    if (updated != 1) {
                        throw new OptimisticConflictException();
                    }
                    // 1) 完整归档旧锚定凭据：保留原锚定操作人与原锚定时间（归档动作本身另记管理员审计）
                    MedicalRecordAnchorHistory prior = findOriginalAnchorHistory(
                            ev.getRecordId(), ev.getVersionNo(), oldTxHashSnapshot, oldAnchorAddress);
                    Long originalOperator = prior != null && prior.getOperatorId() != null
                            ? prior.getOperatorId() : ev.getOperatorId();
                    if (originalOperator == null) originalOperator = adminUserId;
                    Date originalTime = prior != null && prior.getCreatedAt() != null
                            ? prior.getCreatedAt() : originalAnchorTime(ev);
                    MedicalRecordAnchorHistory oldHistory = buildHistoryRow(ev, ev.getAnchorContractId(),
                            oldAnchorAddress, oldGroupId, oldTxHashSnapshot, oldBlockSnapshot,
                            STATUS_SUPERSEDED, originalOperator, originalTime);
                    if (historyMapper.insertHistory(oldHistory) != 1) {
                        throw new IllegalStateException("历史锚定归档写入失败");
                    }
                    // 2) 记录新的当前写入合约（V2）锚定凭据，操作人为本次执行重锚定的管理员
                    MedicalRecordAnchorHistory newHistory = buildHistoryRow(ev, target.getId(),
                            targetAddress, targetGroupId, newTxHash, newBlock,
                            MedicalRecordAnchorHistory.STATUS_ANCHORED, adminUserId, new Date());
                    if (historyMapper.insertHistory(newHistory) != 1) {
                        throw new IllegalStateException("新锚定历史写入失败");
                    }
                    return Boolean.TRUE;
                });
            } catch (OptimisticConflictException e) {
                return reject(actor, evidenceId, 409,
                        "该证据锚定指针已被并发修改，本次重锚定已回滚，请刷新后重试", "OPTIMISTIC_CONFLICT");
            } catch (RuntimeException e) {
                log.error("重锚定本地事务失败，已回滚: evidenceId={}, err={}", evidenceId, e.getMessage(), e);
                return reject(actor, evidenceId, 500,
                        "重锚定本地更新或历史归档失败，事务已回滚：" + errorText(e), "LOCAL_TX_ROLLED_BACK");
            }

            MedicalRecordEvidence afterEv = evidenceMapper.selectById(evidenceId);
            JSONObject postStrict = strictEvidenceVerifier.verify(record, version, afterEv != null ? afterEv : ev, canonical);
            if (!postStrict.getBooleanValue("trusted")) {
                JSONObject out = reject(actor, evidenceId, 502,
                        "重锚定后严格验真未通过：" + postStrict.getJSONArray("reasonCodes"), "POST_REANCHOR_VERIFY_FAILED");
                out.put("verificationStatus", postStrict.getString("verificationStatus"));
                return out;
            }

            if (auditService != null) {
                auditService.adminWrite(actor.getMedicalRole(), actor.getRealName(), ACTION, String.valueOf(evidenceId));
            }
            JSONObject out = new JSONObject();
            out.put("code", 200);
            out.put("reanchored", Boolean.TRUE);
            out.put("trusted", Boolean.TRUE);
            out.put("evidenceId", evidenceId);
            out.put("txHash", newTxHash);
            out.put("blockNumber", newBlock);
            out.put("anchorContractAddress", targetAddress);
            out.put("verificationStatus", postStrict.getString("verificationStatus"));
            out.put("msg", "已重锚定到当前写入合约并归档原锚定历史");
            if (reason != null && !reason.trim().isEmpty()) {
                out.put("reason", reason.trim());
            }
            return out;
        } finally {
            if (locked && evidenceWriteLock != null) {
                try {
                    evidenceWriteLock.unlock(lockKey, lockHolder);
                } catch (RuntimeException e) {
                    log.warn("释放重锚定写锁失败: key={}, err={}", lockKey, e.getMessage());
                }
            }
        }
    }

    private MedicalRecordAnchorHistory findOriginalAnchorHistory(Long recordId, Integer versionNo,
                                                                  String oldTxHash, String oldAddress) {
        List<MedicalRecordAnchorHistory> rows = historyMapper.selectByRecordAndVersion(recordId, versionNo);
        MedicalRecordAnchorHistory found = null;
        if (rows != null) {
            for (MedicalRecordAnchorHistory h : rows) {
                if (h == null) continue;
                if (MedicalRecordAnchorHistory.STATUS_ANCHORED.equals(h.getAnchorStatus())
                        && (h.getTxHash() == null ? oldTxHash == null : h.getTxHash().equalsIgnoreCase(oldTxHash))
                        && sameAddress(h.getContractAddress(), oldAddress)) {
                    found = h;
                }
            }
        }
        return found;
    }

    private static Date originalAnchorTime(MedicalRecordEvidence ev) {
        if (ev.getEvidenceTime() != null) return new Date(ev.getEvidenceTime() * 1000L);
        if (ev.getCreatedAt() != null) return ev.getCreatedAt();
        return new Date();
    }

    private static MedicalRecordAnchorHistory buildHistoryRow(MedicalRecordEvidence ev, Long anchorContractId,
                                                               String address, Integer groupId, String txHash,
                                                               String blockNumber, String anchorStatus,
                                                               Long operatorId, Date createdAt) {
        MedicalRecordAnchorHistory h = new MedicalRecordAnchorHistory();
        h.setRecordId(ev.getRecordId());
        h.setVersionNo(ev.getVersionNo());
        h.setEvidenceId(ev.getId());
        h.setAnchorContractId(anchorContractId);
        h.setContractAddress(address);
        h.setGroupId(groupId);
        h.setTxHash(txHash);
        h.setBlockNumber(blockNumber);
        h.setAnchorStatus(anchorStatus);
        h.setOperatorId(operatorId);
        h.setSource(SOURCE);
        h.setCreatedAt(createdAt);
        return h;
    }

    private <T> T inShortTransaction(Supplier<T> action) {
        if (transactionManager == null) {
            return action.get();
        }
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return template.execute(status -> action.get());
    }

    private JSONObject reject(MedicalActor actor, Long evidenceId, int code, String msg, String reasonCode) {
        if (auditService != null && actor != null) {
            auditService.recordWrite(actor.getMedicalRole(), actor.getRealName(), actor.getSysUserId(),
                    ACTION, String.valueOf(evidenceId), false);
        }
        return fail(code, msg, reasonCode);
    }

    private static JSONObject fail(int code, String msg, String reasonCode) {
        JSONObject out = new JSONObject();
        out.put("code", code);
        out.put("msg", msg);
        out.put("reanchored", Boolean.FALSE);
        JSONArray reasons = new JSONArray();
        reasons.add(reasonCode);
        out.put("reasonCodes", reasons);
        return out;
    }

    private static boolean isAdmin(MedicalActor actor) {
        return actor != null && (actor.isAdmin() || actor.hasSysRole("admin"));
    }

    /** 交易回执（eth_getTransactionReceipt / store 返回回执）成功状态：0 / 0x0 / EVIDENCED */
    private static boolean isTxReceiptSuccessStatus(String raw) {
        if (raw == null) return false;
        String s = raw.trim();
        return "EVIDENCED".equalsIgnoreCase(s) || isZeroStatus(s);
    }

    private static boolean isZeroStatus(String raw) {
        if (raw == null) return false;
        String s = raw.trim();
        if (s.startsWith("0x") || s.startsWith("0X")) s = s.substring(2);
        if (s.isEmpty() || !s.matches("[0-9a-fA-F]+")) return false;
        return new BigInteger(s, 16).signum() == 0;
    }

    private static boolean sameAddress(String a, String b) {
        String x = normalizeAddress(a);
        String y = normalizeAddress(b);
        return x != null && x.equals(y);
    }

    private static String normalizeAddress(String a) {
        String s = nonBlank(a);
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
        String s = nonBlank(raw);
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

    private static String nonBlank(String s) {
        return s == null || s.trim().isEmpty() ? null : s.trim();
    }

    private static String errorText(Exception e) {
        return e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
    }

    private static final class OptimisticConflictException extends RuntimeException {
        private static final long serialVersionUID = 1L;
    }
}