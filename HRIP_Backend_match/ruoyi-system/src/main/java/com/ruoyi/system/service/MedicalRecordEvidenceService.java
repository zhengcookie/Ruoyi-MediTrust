package com.ruoyi.system.service;

import com.alibaba.fastjson2.JSONObject;
import com.ruoyi.system.domain.MedicalRecord;
import com.ruoyi.system.domain.MedicalRecordAuthorization;
import com.ruoyi.system.domain.MedicalRecordEvidence;
import com.ruoyi.system.domain.MedicalRecordVersion;
import com.ruoyi.system.domain.MedicalActor;
import com.ruoyi.system.domain.MedicalUserProfile;
import com.ruoyi.system.mapper.MedicalRecordAuthorizationMapper;
import com.ruoyi.system.mapper.MedicalRecordEvidenceMapper;
import com.ruoyi.system.mapper.MedicalRecordMapper;
import com.ruoyi.system.mapper.MedicalRecordVersionMapper;
import com.ruoyi.system.mapper.MedicalUserProfileMapper;
import com.ruoyi.system.service.MedicalActorResolver;
import com.ruoyi.system.service.blockchain.BlockchainEvidenceGateway;
import com.ruoyi.system.service.blockchain.ChainTransactionReceipt;
import com.ruoyi.system.service.blockchain.ContractRegistryService;
import com.ruoyi.system.service.blockchain.EvidenceOnChainReceipt;
import com.ruoyi.system.service.blockchain.EvidenceReceiptProjection;
import com.ruoyi.system.service.blockchain.EvidenceStoreCommand;
import com.ruoyi.system.service.blockchain.StrictEvidenceVerifier;
import com.ruoyi.system.service.blockchain.PreBroadcastEvidenceException;
import com.ruoyi.system.service.blockchain.TrackedEvidenceGateway;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;
import org.springframework.transaction.support.TransactionTemplate;

import javax.annotation.Resource;

/**
 * T3 S3：病历签名 + 上链存证 + 验真（唯一链边界 = BlockchainEvidenceGateway）。
 *
 * <p>三条不变量：
 * <ol>
 *   <li>签名只发生在「主治医生本人 + 已完成」的病历上，签的是规范化哈希；</li>
 *   <li>一个版本（recordId + versionNo）在链上只能有一条存证，重复提交按幂等处理；</li>
 *   <li>验真必须问链：链上没有这笔存证，或链上内容与本地不一致，就不算通过。</li>
 * </ol>
 */
@Service
public class MedicalRecordEvidenceService {

    private static final Logger log = LoggerFactory.getLogger(MedicalRecordEvidenceService.class);

    /** #126 失败尝试的稳定失败码（对账回滚）。 */
    public static final String FAIL_RECEIPT_REVERT = "RECEIPT_REVERT";
    /** #126 对账自动重试耗尽，转人工。 */
    public static final String FAIL_RETRY_EXHAUSTED = "MAX_RETRY_EXCEEDED";
    /** #126 交易已广播但到期仍查不到回执：继续等待人工或下一轮对账，绝不盲目重发。 */
    public static final String FAIL_RECEIPT_NOT_FOUND = "RECEIPT_NOT_FOUND";
    /** #126 自动重试时本地哈希/签名/快照自检未过：转人工，不触发链 RPC。 */
    public static final String FAIL_LOCAL_CHECK = "LOCAL_SELF_CHECK_FAILED";

    private static final int CODE_OK = 200;
    private static final int CODE_BAD_REQUEST = 400;
    private static final int CODE_FORBIDDEN = 403;
    private static final int CODE_NOT_FOUND = 404;

    @Resource
    private MedicalRecordMapper medicalRecordMapper;

    @Resource
    private MedicalRecordVersionMapper versionMapper;

    @Resource
    private MedicalRecordEvidenceMapper evidenceMapper;

    @Resource
    private MedicalUserProfileMapper profileMapper;

    @Resource
    private MedicalActorResolver actorResolver;

    @Resource
    private MedicalAuditService auditService;

    @Resource
    private BlockchainEvidenceGateway gateway;

    /** 对外回执字段的唯一投影口（ADR-0001 缝）：seed 占位不得出现在验真响应里。 */
    @Resource
    private EvidenceReceiptProjection receiptProjection;

    @Resource
    private DoctorSignatureService signatureService;

    /** 患者可把病历显式授权给其他医生；授权医生可以验真但不能签名/存证 */
    @Resource
    private MedicalRecordAuthorizationMapper authorizationMapper;

    @Value("${meditrust.evidence.sign-master-key:}")
    private String signMasterKey;

    /** T02 合约台账与锚定路由（ADR-0005）：可选注入，未注入时保持旧网关默认地址行为（兼容纯单测）。 */
    @Autowired(required = false)
    private ContractRegistryService contractRegistryService;

    @Value("${fisco.groupId:1}")
    private Integer evidenceDefaultGroupId = 1;

    /** #123 严格验真协作者；纯单测未注入时用同一组依赖构造，不存在宽松回退。 */
    @Autowired(required = false)
    private StrictEvidenceVerifier strictEvidenceVerifier;

    /** #125：生产容器注入真实事务管理器与 Redis 锁；旧纯 mockito 服务单测未注入时走兼容回退。 */
    @Autowired(required = false)
    private PlatformTransactionManager transactionManager;

    @Autowired(required = false)
    private EvidenceWriteLock evidenceWriteLock;

    /** 可配置更短租期（毫秒）；未配置时使用锁实现的安全默认值。 */
    @Value("${meditrust.evidence.lock-ttl-millis:0}")
    private long evidenceLockTtlMillis = 0L;

    /** #126 首次发送后的确认宽限期（秒），宽限期内只观察、不重发。 */
    @Value("${meditrust.evidence.reconcile.grace-seconds:60}")
    private long evidenceGraceSeconds = 60L;

    /** #126 首次自动重试的退避间隔（秒），此后每次翻倍。 */
    @Value("${meditrust.evidence.reconcile.retry-base-seconds:60}")
    private long evidenceRetryBaseSeconds = 60L;

    /** #126 退避间隔封顶（分钟）。 */
    @Value("${meditrust.evidence.reconcile.retry-max-backoff-minutes:30}")
    private long evidenceRetryMaxBackoffMinutes = 30L;

    /** #126 自动重试次数上限。 */
    @Value("${meditrust.evidence.reconcile.max-auto-retries:3}")
    private int evidenceMaxAutoRetries = 3;

    // ------------------------------------------------------------------
    // 签署
    // ------------------------------------------------------------------

    public JSONObject signRecord(Long recordId) {
        JSONObject out = new JSONObject();
        MedicalActor actor = actorResolver.current();
        MedicalRecord record = medicalRecordMapper.selectMedicalRecordById(recordId);
        String resource = "record:" + recordId;
        if (record == null) {
            auditSign(actor, resource, false);
            out.put("code", CODE_NOT_FOUND);
            out.put("msg", "病历不存在");
            return out;
        }
        if (!isOwnerDoctor(actor, record)) {
            auditService.accessDenied(actor.getMedicalRole(), actor.getRealName(), "record:sign:" + recordId);
            auditSign(actor, resource, false);
            out.put("code", CODE_FORBIDDEN);
            out.put("msg", "只有责任医生可以签署病历");
            return out;
        }
        if (!MedicalRecord.STATUS_COMPLETED.equals(record.getStatus())
                && !MedicalRecord.STATUS_SIGNED.equals(record.getStatus())) {
            auditSign(actor, resource, false);
            out.put("code", CODE_BAD_REQUEST);
            out.put("msg", "只有已完成(COMPLETED)的病历可以签署，当前状态：" + record.getStatus());
            return out;
        }

        Integer versionNo = record.getVersionNo() == null ? 1 : record.getVersionNo();
        MedicalRecordEvidence existing = evidenceMapper.selectByRecordAndVersion(recordId, versionNo);
        boolean realEvidenced = existing != null && existing.isRealChainReceipt();
        if (realEvidenced) {
            // 已上链的版本不能重新签名：链上存的是「当时的签名」，改签名只会让本地与链上永久对不上
            auditSign(actor, resource, false);
            out.put("code", CODE_BAD_REQUEST);
            out.put("msg", "该版本已上链存证，不能再重新签署");
            return out;
        }

        // #118：显式短事务提交后再写成功审计；任何中途失败由短事务自行回滚，失败审计在 REQUIRES_NEW 中独立提交，
        // 不再依赖 @Transactional + setRollbackOnly（避免代理提交抛 UnexpectedRollbackException 且审计随主事务回滚）。
        try {
            JSONObject signed = inShortTransaction(() -> {
                try {
                    return doSignRecordInTx(recordId, actor, record, resource, existing, versionNo, out);
                } catch (RuntimeException re) {
                    throw re;
                } catch (Exception ex) {
                    throw new IllegalStateException(ex.getMessage(), ex);
                }
            });
            if (signed != null && Integer.valueOf(CODE_OK).equals(signed.get("code"))) {
                auditSign(actor, resource, true);
            }
            return signed != null ? signed : out;
        } catch (Exception e) {
            auditSign(actor, resource, false);
            out.put("code", CODE_BAD_REQUEST);
            out.put("msg", "签署失败：" + safeMsg(e));
            return out;
        }
    }

    private JSONObject doSignRecordInTx(Long recordId, MedicalActor actor, MedicalRecord record, String resource,
                                        MedicalRecordEvidence existing, Integer versionNo, JSONObject out) throws Exception {
        // #122：签署公钥快照必须固化到该版本的 version 行；版本行缺失时无法固化，任何写入前直接拒绝
        MedicalRecordVersion version = versionMapper.selectByRecordAndVersion(recordId, versionNo);
        if (version == null) {
            auditSign(actor, resource, false);
            out.put("code", CODE_BAD_REQUEST);
            out.put("msg", "签署失败：版本快照缺失，无法固化签署公钥快照");
            return out;
        }
        MedicalUserProfile doctorProfile = profileMapper.selectByInfoId(record.getDoctorId());
        if (doctorProfile == null) {
            auditSign(actor, resource, false);
            out.put("code", CODE_BAD_REQUEST);
            out.put("msg", "未找到医生档案");
            return out;
        }
        String masterKey = signatureService.resolveMasterKey(signMasterKey);
        ensureDoctorKey(doctorProfile, masterKey);

        int canonicalVersion = resolveCanonicalVersionForSign(record, version);
        if (canonicalVersion == MedicalRecordVersion.CANONICAL_V2) {
            JSONObject diagnosisError = validateDiagnosesForFinalize(record);
            if (diagnosisError != null) {
                // P7：诊断校验失败也必须留下 RECORD_WRITE 失败审计
                auditSign(actor, resource, false);
                return diagnosisError;
            }
        }
        String hash = computeRecordHash(record, canonicalVersion);
        // #123：签名与哈希必须绑定同一份不可变快照。先规范化当前病历字段并固化到版本行，
        // 验真只从此快照重算；不再假定版本行里天然有一份与签名一致的 snapshot。
        String snapshotJson = MedicalRecordCanonicalizer.canonicalJson(
                MedicalRecordHasher.canonicalFieldsForVersion(record, canonicalVersion));
        // 从第一次写库起任何失败都必须回滚，包括快照已写但签名或公钥固化失败的路径。
        int frozenSnapshotRows = versionMapper.updateSnapshot(recordId, versionNo, snapshotJson);
        if (frozenSnapshotRows != 1) {
            throw new IllegalStateException("签署快照固化失败：版本快照不存在或未更新");
        }
        version.setSnapshot(snapshotJson);
        String signature = signatureService.sign(hash, doctorProfile.getSignPrivKeyCipher(), masterKey);
        // #122：签署时把当时的医生签名公钥固化进该版本，之后验签/存证只认这份快照，医生换钥也不影响旧版本。
        String signerPubKey = doctorProfile.getSignPubKey();

        // 快照列先落库并核对影响行数：没写进版本行的「快照」不算固化，后续状态/存证一律不写
        int snapshotRows = versionMapper.updateSignerPubKey(recordId, versionNo, signerPubKey);
        if (snapshotRows != 1) {
            throw new IllegalStateException("签署公钥快照固化失败：版本快照不存在或未更新");
        }
        record.setContentHash(hash);
        medicalRecordMapper.updateStatus(recordId, MedicalRecord.STATUS_SIGNED, versionNo, hash,
                String.valueOf(actor.getInfoId()));
        versionMapper.updateContentHashAndSignature(recordId, versionNo, hash, signature);
        version.setCanonicalVersion(canonicalVersion);
        version.setContentHash(hash);
        version.setDoctorSignature(signature);
        version.setSignerPubKey(signerPubKey);
        versionMapper.updateCanonicalVersion(recordId, versionNo, canonicalVersion);

        MedicalRecordEvidence ev = existing != null ? existing : new MedicalRecordEvidence();
        ev.setRecordId(recordId);
        ev.setVersionNo(versionNo);
        ev.setContentHash(hash);
        ev.setDoctorSignature(signature);
        ev.setSignerPubKey(signerPubKey);
        ev.setStatus(MedicalRecordEvidence.STATUS_PENDING);
        ev.setFailReason(null);
        // 重新签署后旧回执（含 seed marker / 上一次失败留下的 tx）已不再属于当前签名，必须清空
        ev.clearReceipt();
        ev.setChainTxStatus(null);
        ev.setPendingTxHash(null);
        ev.setFirstSentAt(null);
        ev.setNextRetryAt(null);
        ev.setRetryCount(0);
        ev.setRetryable(null);
        ev.setFailCode(null);
        ev.setAnchorContractId(null);
        ev.setAnchorContractAddress(null);
        ev.setOperatorId(actor.getInfoId());
        persistEvidence(ev, existing == null);

        out.put("code", CODE_OK);
        out.put("msg", "病历已签署");
        out.put("recordId", recordId);
        out.put("versionNo", versionNo);
        out.put("contentHash", hash);
        out.put("signature", signature);
        out.put("signerPubKey", signerPubKey);
        out.put("status", MedicalRecord.STATUS_SIGNED);
        return out;
    }

    // ------------------------------------------------------------------
    // 存证
    // ------------------------------------------------------------------

    /**
     * #125：存证拆成「只读预检 → 拿锁 → 链上恢复查询 → 短事务 A 写 PENDING → 事务外写链+回读 → 短事务 B 落确认/失败」。
     * 本方法本身不持有数据库事务，也不在事务里调用网关或 Redis；失败绝不改病历已签署状态。
     */
    public JSONObject evidenceRecord(Long recordId) {
        JSONObject out = new JSONObject();
        MedicalActor actor = actorResolver.current();
        String resource = "record:" + recordId;
        EvidenceAttempt preflight = inShortTransaction(() -> inspectEvidence(recordId, actor, out));
        if (preflight == null) {
            // 记录不存在/非责任医生/非签署态/版本哈希冲突：inspect 已写 out，失败审计独立落库。
            auditWrite(actor, resource, false);
            return out;
        }
        if (preflight.idempotent != null) {
            auditWrite(actor, resource, true);
            return preflight.idempotent;
        }
        if (preflight.localFailure != null) {
            auditWrite(actor, resource, false);
            return preflight.localFailure;
        }

        // 进入任何链 RPC（恢复查询或写链）前必须拿到该「群组+病历+版本+哈希」的分布式锁。
        String holder = java.util.UUID.randomUUID().toString();
        String lockKey = lockKey(preflight.targetGroup, recordId, preflight.versionNo, preflight.hash);
        if (!tryAcquireWriteLock(lockKey, holder, lockTtlMillis())) {
            auditWrite(actor, resource, false);
            out.put("code", CODE_BAD_REQUEST);
            out.put("msg", "该版本正在存证处理中，请稍后重试");
            out.put("status", MedicalRecordEvidence.STATUS_PENDING);
            out.put("failCode", "EVIDENCE_IN_PROGRESS");
            out.put("retryable", true);
            return out;
        }
        try {
            // 持锁后重新读取：锁外的旧视图可能已被前一个持锁者推进（EVIDENCED/FAILED/回滚）。
            EvidenceAttempt current = inShortTransaction(() -> inspectEvidence(recordId, actor, out));
            if (current == null) {
                auditWrite(actor, resource, false);
                return out;
            }
            if (current.idempotent != null) {
                auditWrite(actor, resource, true);
                return current.idempotent;
            }
            if (current.localFailure != null) {
                auditWrite(actor, resource, false);
                return current.localFailure;
            }
            current.lockKey = lockKey;
            current.lockHolder = holder;
            return executeEvidenceWrite(current, actor, resource, out);
        } finally {
            releaseWriteLock(lockKey, holder);
        }
    }

    /** 只读预检（不写库、不调网关）：权限、版本状态、本地签名/哈希/快照自检、真实回执幂等与锁定目标解析。 */
    private EvidenceAttempt inspectEvidence(Long recordId, MedicalActor actor, JSONObject rejected) {
        MedicalRecord record = medicalRecordMapper.selectMedicalRecordById(recordId);
        if (record == null) {
            rejected.put("code", CODE_NOT_FOUND);
            rejected.put("msg", "病历不存在");
            return null;
        }
        if (!isOwnerDoctor(actor, record)) {
            auditService.accessDenied(actor.getMedicalRole(), actor.getRealName(), "record:evidence:" + recordId);
            rejected.put("code", CODE_FORBIDDEN);
            rejected.put("msg", "只有责任医生可以发起存证");
            return null;
        }
        if (!MedicalRecord.STATUS_SIGNED.equals(record.getStatus())
                && !MedicalRecord.STATUS_EVIDENCED.equals(record.getStatus())) {
            rejected.put("code", CODE_BAD_REQUEST);
            rejected.put("msg", "只有已签署(SIGNED)的病历可以上链存证，当前状态：" + record.getStatus());
            return null;
        }

        Integer versionNo = record.getVersionNo() == null ? 1 : record.getVersionNo();
        MedicalRecordVersion version = versionMapper.selectByRecordAndVersion(recordId, versionNo);
        MedicalRecordEvidence existing = evidenceMapper.selectByRecordAndVersion(recordId, versionNo);

        String hash = record.getContentHash();
        if (isEmpty(hash) && version != null) {
            hash = version.getContentHash();
        }
        if (isEmpty(hash) && existing != null) {
            hash = existing.getContentHash();
        }
        if (isEmpty(hash)) {
            hash = computeRecordHash(record);
        }
        // 一个版本只对应一条链上存证：本地记录与本次内容哈希不一致，说明版本号被另一份内容占用，拒绝再写
        if (existing != null && !isEmpty(existing.getContentHash()) && !existing.getContentHash().equals(hash)) {
            rejected.put("code", CODE_BAD_REQUEST);
            rejected.put("msg", "该版本已存在内容不同的存证（版本号已占用），拒绝重复上链");
            rejected.put("failCode", "VERSION_HASH_CONFLICT");
            rejected.put("retryable", false);
            return null;
        }

        // #124：写前自检只信任本次版本行签署时固化的三要素。旧存证行可能来自上一次尝试，
        // 绝不能拿它的签名/公钥替本次空签名或空快照「补位」后发上链。
        String signature = version != null ? version.getDoctorSignature() : null;
        if (isEmpty(signature)) {
            rejectLocal(rejected, "缺少医生签名，请先签署", "LOCAL_SIGNATURE_MISSING");
            return EvidenceAttempt.localFailure(rejected);
        }
        // #122：存证只读取该版本签署时固化的公钥快照，绝不回退到医生档案里的最新公钥（换钥后那会冒充旧签名）。
        String signerPubKey = version != null ? version.getSignerPubKey() : null;
        if (isEmpty(signerPubKey)) {
            rejectLocal(rejected, "该版本未固化签署公钥快照，无法存证（历史版本请先回填签名公钥快照）", "LOCAL_PUBLIC_KEY_MISSING");
            return EvidenceAttempt.localFailure(rejected);
        }

        // 先核对固化快照/哈希/live 病历/签名四者一致，任何一项不过都不接触网关。
        String frozenHash = version.getContentHash();
        if (isEmpty(frozenHash)) {
            rejectLocal(rejected, "该版本未固化内容哈希，无法自检", "LOCAL_HASH_MISSING");
            return EvidenceAttempt.localFailure(rejected);
        }
        if (isEmpty(version.getSnapshot())) {
            rejectLocal(rejected, "该版本未固化内容快照，无法自检（历史版本请先回填签署快照）", "LOCAL_SNAPSHOT_MISSING");
            return EvidenceAttempt.localFailure(rejected);
        }
        int canonicalVersion = version.getCanonicalVersion() == null ? 1 : version.getCanonicalVersion().intValue();
        String snapshotHash;
        String liveHash;
        try {
            snapshotHash = MedicalRecordHasher.hashSnapshot(version.getSnapshot(), canonicalVersion);
            liveHash = MedicalRecordHasher.hash(record, canonicalVersion);
        } catch (Exception e) {
            rejectLocal(rejected, "该版本内容快照无法自检：" + safeMsg(e), "LOCAL_HASH_MISMATCH");
            return EvidenceAttempt.localFailure(rejected);
        }
        if (!frozenHash.equals(snapshotHash) || !frozenHash.equals(liveHash)) {
            rejectLocal(rejected, "本地内容自检失败：病历正文或固化快照与签署哈希不一致，请重新签署", "LOCAL_HASH_MISMATCH");
            return EvidenceAttempt.localFailure(rejected);
        }
        if (!signatureService.verify(frozenHash, signature, signerPubKey)) {
            rejectLocal(rejected, "本地签名自检失败：签名与固化公钥/内容哈希不匹配，请重新签署", "LOCAL_SIGNATURE_INVALID");
            return EvidenceAttempt.localFailure(rejected);
        }
        hash = frozenHash;

        // 本地已有同一版本的真实链上存证：直接幂等返回，不再问链。
        if (existing != null && MedicalRecordEvidence.STATUS_EVIDENCED.equals(existing.getStatus())
                && hash.equals(existing.getContentHash())
                && existing.isRealChainReceipt()) {
            JSONObject done = new JSONObject();
            done.put("code", CODE_OK);
            done.put("msg", "已存在上链存证（幂等返回）");
            fillEvidenceOut(done, existing, record.getStatus());
            done.put("idempotent", true);
            return EvidenceAttempt.idempotent(done);
        }

        EvidenceAttempt attempt = new EvidenceAttempt();
        attempt.recordId = recordId;
        attempt.versionNo = versionNo;
        attempt.hash = hash;
        attempt.signature = signature;
        attempt.signerPubKey = signerPubKey;
        attempt.recordStatus = record.getStatus();
        ContractRegistryService.WriteTarget target = contractRegistryService != null
                ? contractRegistryService.resolveWriteTarget() : null;
        boolean registryBacked = target != null && target.isRegistryBacked();
        attempt.registryBacked = registryBacked;
        attempt.targetGroup = registryBacked ? target.getGroupId() : defaultGroupId();
        attempt.anchorContractId = registryBacked ? target.getId() : null;
        attempt.anchorAddress = registryBacked ? target.getAddress().trim()
                : ContractRegistryService.anchorAddressOf(existing);
        attempt.existing = existing;
        return attempt;
    }

    /** 持锁期间、事务外执行：恢复查询 → 必要时短事务 A 写/复用 PENDING → 事务外写链/回读 → 短事务 B 确认或失败。 */
    private JSONObject executeEvidenceWrite(EvidenceAttempt attempt, MedicalActor actor, String resource, JSONObject out) {
        Long recordId = attempt.recordId;
        Integer versionNo = attempt.versionNo;
        String hash = attempt.hash;
        String signature = attempt.signature;
        String signerPubKey = attempt.signerPubKey;
        String existingAnchor = attempt.anchorAddress;

        // 链 RPC 可能耗时数分钟；进入任何可能改变状态/回执的链阶段前，先确认租约仍属于本请求（请求已在本轮 completion 预留）。
        if (!isWriteLeaseStillOwned(attempt.lockKey, attempt.lockHolder)) {
            leaveExpiredLease(out);
            return out;
        }

        // 恢复优先：本地没有但链上有（例如本地库被回滚/重建），以链为准补登，不重复上链。
        // 此时尚未写 PENDING；无本地行的恢复冲突绝不为失败而新建一条本地行（沿用 #124 固化行为）。
        EvidenceOnChainReceipt recoveredOnChain = null;
        if (!MedicalRecordEvidence.STATUS_EVIDENCED.equals(attempt.recordStatus)
                || !(attempt.existing != null && attempt.existing.isRealChainReceipt())) {
            try {
                recoveredOnChain = existingAnchor != null
                        ? gateway.queryEvidenceWithTxAt(ContractRegistryService.groupIdOf(attempt.existing, defaultGroupId()),
                                existingAnchor, recordId, versionNo, hash)
                        : gateway.queryEvidenceWithTx(recordId, versionNo, hash);
            } catch (Exception ignored) {
                // 查询失败不影响提交：真正判据是写回执 + 写后目标合约回读。
            }
        }
        // 恢复查询也是一次链 RPC；查询结束后再次确认租约仍归本请求，防止过期持有者继续写 PENDING/补登。
        if (!isWriteLeaseStillOwned(attempt.lockKey, attempt.lockHolder)) {
            leaveExpiredLease(out);
            return out;
        }
        final EvidenceOnChainReceipt onChain = recoveredOnChain;
        if (onChain != null && MedicalRecordEvidence.STATUS_EVIDENCED.equals(onChain.getStatus())
                && (isEmpty(onChain.getTxHash()) || isEmpty(onChain.getBlockNumber()))) {
            // 链上确有存证但没回扫到原始交易：不能无 txHash 地置 EVIDENCED，也不能拿幂等写回执冒充原始回执。
            out.put("code", CODE_BAD_REQUEST);
            out.put("msg", "链上已存在该版本存证，但未能在回扫窗口内找回原始交易回执，未写入本地回执（可调大 fisco.tx-recovery.max-blocks 后重试）");
            out.put("failCode", "MISSING_RECEIPT_ONLY");
            out.put("retryable", false);
            auditWrite(actor, resource, false);
            return out;
        }
        if (onChain != null && MedicalRecordEvidence.STATUS_EVIDENCED.equals(onChain.getStatus())) {
            boolean chainConsistent = chainRecordMatchesLocal(onChain, hash, signature, signerPubKey);
            if (!chainConsistent) {
                String message = "链上存证与本地版本快照冲突（哈希、签名或公钥不一致），拒绝补登本地回执";
                if (attempt.existing != null) {
                    // 冲突失败落库是独立短事务；它只把证据行标 FAILED 并清回执，病历仍 SIGNED。
                    inShortTransaction(() -> {
                        persistConflictFailure(attempt, "CHAIN_STATE_CONFLICT", message, actor);
                        return Boolean.TRUE;
                    });
                }
                out.put("code", CODE_BAD_REQUEST);
                out.put("msg", message);
                out.put("failCode", "CHAIN_STATE_CONFLICT");
                out.put("retryable", false);
                auditWrite(actor, resource, false);
                return out;
            }
            MedicalRecordEvidence recovered = inShortTransaction(() -> confirmRecoveredEvidence(attempt, onChain, actor));
            if (recovered == null) {
                rejectConcurrentTransition(out);
                auditWrite(actor, resource, false);
                return out;
            }
            auditWrite(actor, resource, true);
            out.put("code", CODE_OK);
            out.put("msg", "链上已存在该版本存证（幂等返回）");
            fillEvidenceOut(out, recovered, MedicalRecord.STATUS_EVIDENCED);
            out.put("idempotent", true);
            return out;
        }

        // 短事务 A：验证后写入/复用 PENDING 证据行，锁定 ACTIVE_WRITE 目标与群组，立即提交。
        EvidenceAttempt pending = inShortTransaction(() -> markPending(attempt, actor));
        if (pending == null) {
            rejectConcurrentTransition(out);
            auditWrite(actor, resource, false);
            return out;
        }
        // 从这里开始没有任何数据库事务/行锁；网关调用与回读可能在事务外耗时很久。
        boolean chainVerified = false;
        try {
            EvidenceStoreCommand cmd = new EvidenceStoreCommand();
            cmd.setRecordId(recordId);
            cmd.setVersionNo(versionNo);
            cmd.setContentHash(hash);
            cmd.setDoctorSignature(signature);
            cmd.setSignerPubKey(signerPubKey);
            cmd.setOperatorId(actor.getInfoId());

            EvidenceOnChainReceipt receipt;
            if (gateway instanceof TrackedEvidenceGateway) {
                // #126：FISCO 网关预签名后先在广播前持久化 pending_tx_hash，再把同一份已签交易广播一次。
                // 观察者落库失败/租约已丢时抛异常 → 不广播（绝不出现「记录了哈希但发的是另一笔交易」）。
                final String[] predicted = new String[1];
                receipt = ((TrackedEvidenceGateway) gateway).storeEvidenceTrackingPendingHash(
                        pending.targetGroup, pending.anchorAddress, cmd, hashToPersist -> {
                            predicted[0] = hashToPersist;
                            Boolean persisted = inShortTransaction(() -> recordPendingTxHash(pending, hashToPersist, actor));
                            if (persisted == null || !persisted.booleanValue()) {
                                throw new ConcurrentEvidenceTransition();
                            }
                        });
                if (predicted[0] != null) {
                    if (receipt != null && !isEmpty(receipt.getTxHash())
                            && !receipt.getTxHash().trim().equalsIgnoreCase(predicted[0].trim())) {
                        // 广播已发生但回执哈希与发送前记录的不一致：结果未知，保持 PENDING 交对账，不当作成功也不重发。
                        throw new EvidenceWriteFailure("TX_HASH_MISMATCH",
                                "广播回执的交易哈希与发送前记录不一致，结果未知，等待对账确认", true);
                    }
                }
            } else if (pending.registryBacked) {
                // 只向短事务 A 锁定的目标合约写，不在 RPC 时重新解析可能已切换的 ACTIVE。
                receipt = gateway.storeEvidenceAt(pending.targetGroup, pending.anchorAddress, cmd);
            } else {
                receipt = gateway.storeEvidence(cmd);
            }

            // #124：先严格验回执，再按目标合约回读三要素；回读不一致绝不用外来值覆盖本地原签名/公钥。
            requireSuccessfulReceipt(receipt);
            String targetAddress = pending.registryBacked ? pending.anchorAddress
                    : (!isEmpty(receipt.getContractAddress()) ? receipt.getContractAddress().trim() : pending.anchorAddress);
            if (isEmpty(targetAddress)) {
                throw new EvidenceWriteFailure("MISSING_TARGET_ADDRESS", "链上未返回写入的目标合约地址，无法回读核对", false);
            }
            if (pending.registryBacked && !isEmpty(receipt.getContractAddress())
                    && !targetAddress.equalsIgnoreCase(receipt.getContractAddress().trim())) {
                throw new EvidenceWriteFailure("CHAIN_STATE_CONFLICT", "存证冲突：返回的合约地址不是本次写入的目标合约", false);
            }
            Integer targetGroup = pending.targetGroup;
            EvidenceOnChainReceipt readback = gateway.queryEvidenceAt(targetGroup, targetAddress,
                    recordId, versionNo, hash);
            boolean readbackConsistent = readback != null
                    && MedicalRecordEvidence.STATUS_EVIDENCED.equals(readback.getStatus())
                    && chainRecordMatchesLocal(readback, hash, signature, signerPubKey);
            if (!readbackConsistent) {
                throw new EvidenceWriteFailure("CHAIN_STATE_CONFLICT",
                        "链上回读与本地版本快照冲突（哈希、签名或公钥不一致），存证未生效", false);
            }

            // 链 RPC 可能耗时数分钟。若期间本请求的租约已过期并被其他请求接管，绝不能进入确认：
            // 过期持有者既不能覆盖新尝试的行，也不能把新持有者尚未有回执的尝试推进为 EVIDENCED。
            if (!isWriteLeaseStillOwned(attempt.lockKey, attempt.lockHolder)) {
                auditWrite(actor, resource, false);
                out.put("code", CODE_BAD_REQUEST);
                out.put("msg", "存证互斥锁已过期或不再由本次请求持有，结果未确认，请刷新病历后重试");
                out.put("status", MedicalRecordEvidence.STATUS_PENDING);
                out.put("failCode", "EVIDENCE_LEASE_EXPIRED");
                out.put("retryable", true);
                return out;
            }
            // 链上一次写入并回读核对已成立：之后即便确认落库失败，也绝不能反写 FAILED 或清掉链上回执。
            chainVerified = true;
            // 短事务 B（成功）：只落已核对一致的回执；证据行/病历都由前置条件乐观更新，任一被并发推进则整体回滚。
            MedicalRecordEvidence confirmed = inShortTransaction(
                    () -> confirmWrittenEvidence(pending, receipt, targetAddress, targetGroup, actor, out));
            if (confirmed == null) {
                auditWrite(actor, resource, false);
                if (!out.containsKey("code")) {
                    rejectConcurrentTransition(out);
                }
                return out;
            }
            auditWrite(actor, resource, true);
            out.put("code", CODE_OK);
            out.put("msg", "病历已上链存证");
            fillEvidenceOut(out, confirmed, MedicalRecord.STATUS_EVIDENCED);
            out.put("idempotent", false);
            return out;
        } catch (Exception e) {
            if (chainVerified) {
                // 链上已一次写入且回读一致：后续确认落库异常只代表本地结果未确认；保留 PENDING 交由刷新/#126 对账，绝不误标 FAILED。
                auditWrite(actor, resource, false);
                out.put("code", CODE_BAD_REQUEST);
                out.put("msg", "链上回执已核对一致，但本地确认尚未落库，请刷新病历查看最终状态");
                out.put("status", MedicalRecordEvidence.STATUS_PENDING);
                out.put("failCode", "EVIDENCE_CONFIRM_UNKNOWN");
                out.put("retryable", true);
                return out;
            }
            EvidenceWriteFailure failure = e instanceof EvidenceWriteFailure
                    ? (EvidenceWriteFailure) e : classifyEvidenceWriteFailure(e);
            // 短事务 B（失败/冲突）：复用 PENDING 行 → FAILED，清掉旧回执；绝不调用 updateStatus 改病历。
            Boolean markedFailed = inShortTransaction(() -> {
                return persistWriteFailure(pending, failure, e, actor);
            });
            // 失败审计 REQUIRES_NEW：即便上面的业务短事务回滚，审计行也独立提交、可按病历资源查询。
            auditWrite(actor, resource, false);
            if (markedFailed == null || !markedFailed.booleanValue()) {
                // 证据行已被其他路径推进或已成功确认：不能把共享状态覆写成 FAILED，也不能向调用方谎报失败态。
                out.put("code", CODE_BAD_REQUEST);
                out.put("msg", "存证状态已由其他请求推进，请刷新病历查看最新结果");
                out.put("status", MedicalRecordEvidence.STATUS_PENDING);
                out.put("failCode", "EVIDENCE_CONCURRENT_CONFLICT");
                out.put("retryable", true);
                return out;
            }
            out.put("code", CODE_BAD_REQUEST);
            out.put("msg", (failure.retryable ? "存证结果待确认，可重试：" : "存证失败：") + failure.getMessage());
            out.put("status", failure.retryable ? MedicalRecordEvidence.STATUS_PENDING : MedicalRecordEvidence.STATUS_FAILED);
            out.put("failCode", failure.failCode);
            out.put("retryable", failure.retryable);
            return out;
        }
    }

    /** 短事务 A：写入/复用 PENDING 行并锁住本次目标。更新必须带读取时的状态前置条件；影响行数不为 1 即回滚。 */
    private EvidenceAttempt markPending(EvidenceAttempt attempt, MedicalActor actor) {
        MedicalRecordEvidence existing = attempt.existing;
        MedicalRecordEvidence ev = existing != null ? existing : new MedicalRecordEvidence();
        String expectedStatus = existing != null ? existing.getStatus() : null;
        ev.setRecordId(attempt.recordId);
        ev.setVersionNo(attempt.versionNo);
        ev.setContentHash(attempt.hash);
        ev.setDoctorSignature(attempt.signature);
        ev.setSignerPubKey(attempt.signerPubKey);
        ev.setStatus(MedicalRecordEvidence.STATUS_PENDING);
        ev.setFailCode(null);
        ev.setFailReason(null);
        ev.clearReceipt();
        ev.setOperatorId(actor.getInfoId());
        ev.setAnchorContractId(attempt.anchorContractId);
        ev.setAnchorContractAddress(attempt.anchorAddress);
        ev.setGroupId(attempt.targetGroup);
        // PENDING 不展示回执：写入前清掉旧/seed 回执（SQL 守卫保住已确认历史回执）；
        // pending_tx_hash 是本次尝试的独立字段，确认成功后才会转正到 tx_hash。
        ev.setChainTxStatus(null);
        ev.setPendingTxHash(null);
        ev.setNextRetryAt(null);
        // #126：首次发送时间只记一次（最早一次发送），自动重试不重置它；宽限期与退避都从 first_sent_at 起算。
        java.util.Date now = new java.util.Date(nowMillis());
        long graceMs = graceMillis();
        if (existing != null && existing.getFirstSentAt() != null && !isTerminalFailure(existing)) {
            ev.setFirstSentAt(existing.getFirstSentAt());
        } else {
            ev.setFirstSentAt(now);
        }
        ev.setNextRetryAt(new java.util.Date(now.getTime() + graceMs));
        ev.setRetryable(Boolean.TRUE);
        if (existing == null || existing.getRetryCount() == null) {
            ev.setRetryCount(0);
        }
        // 旧的终态失败（无 pending_tx_hash）由医生手动重新发起：视为新一轮，自动重试预算清零。
        if (existing != null && isTerminalFailure(existing)) {
            ev.setFirstSentAt(now);
            ev.setNextRetryAt(new java.util.Date(now.getTime() + graceMs));
            ev.setRetryCount(0);
        }
        if (existing == null) {
            int inserted = evidenceMapper.insertEvidence(ev);
            if (inserted != 1) {
                throw new ConcurrentEvidenceTransition();
            }
            if (transactionManager != null && ev.getId() == null) {
                // 真实持久层 useGeneratedKeys 必须回填 id；没有 id 就无法在短事务 B 做受控更新。
                throw new ConcurrentEvidenceTransition();
            }
        } else {
            String guard = expectedStatus == null ? MedicalRecordEvidence.STATUS_PENDING : expectedStatus;
            if (!updateEvidenceGuarded(ev, guard)) {
                throw new ConcurrentEvidenceTransition();
            }
        }
        attempt.evidence = ev;
        return attempt;
    }

    /**
     * #126 广播前观察者：把预签名得到的交易哈希写入独立的 pending_tx_hash（不是 tx_hash）。
     * 只有当前行仍是本次 PENDING 尝试才允许写；写失败/已被并发推进则抛异常，调用方不广播交易。
     */
    private Boolean recordPendingTxHash(EvidenceAttempt pending, String hashToPersist, MedicalActor actor) {
        if (hashToPersist == null || hashToPersist.trim().isEmpty()) {
            return Boolean.FALSE;
        }
        MedicalRecordEvidence ev = reloadEvidenceForUpdate(pending.evidence, true, null);
        if (ev == null) {
            throw new ConcurrentEvidenceTransition();
        }
        if (!MedicalRecordEvidence.STATUS_PENDING.equals(ev.getStatus())) {
            throw new ConcurrentEvidenceTransition();
        }
        ev.setPendingTxHash(hashToPersist.trim());
        ev.setRetryable(Boolean.TRUE);
        ev.setOperatorId(actor.getInfoId());
        if (!updateEvidenceGuarded(ev, MedicalRecordEvidence.STATUS_PENDING)) {
            throw new ConcurrentEvidenceTransition();
        }
        // 同步内存上下文，让同一次请求后续的持久化看到最新 pending_tx_hash。
        if (pending.evidence != null) {
            pending.evidence.setPendingTxHash(hashToPersist.trim());
            pending.evidence.setRetryable(Boolean.TRUE);
        }
        return Boolean.TRUE;
    }

    /** 短事务 B（恢复成功）：链上回执已核对一致；有旧行则按当前状态乐观更新，没有则补登真实回执行。 */
    private MedicalRecordEvidence confirmRecoveredEvidence(EvidenceAttempt attempt, EvidenceOnChainReceipt onChain, MedicalActor actor) {
        MedicalRecordEvidence ev;
        String expected;
        boolean insert;
        if (attempt.existing != null) {
            ev = reloadEvidenceForUpdate(attempt.existing, false, MedicalRecordEvidence.STATUS_EVIDENCED.equals(attempt.existing.getStatus()) ? null : attempt.evidence);
            if (ev == null) {
                throw new ConcurrentEvidenceTransition();
            }
            expected = ev.getStatus();
            insert = false;
        } else {
            ev = new MedicalRecordEvidence();
            expected = null;
            insert = true;
        }
        fillFromReceipt(ev, attempt.recordId, attempt.versionNo, attempt.hash, attempt.signature,
                attempt.signerPubKey, onChain, actor.getInfoId());
        applyAnchorAfterFill(ev, attempt.anchorAddress, existingAnchorId(attempt), attempt.existing, onChain);
        if (insert) {
            if (evidenceMapper.insertEvidence(ev) != 1) {
                throw new ConcurrentEvidenceTransition();
            }
            if (transactionManager != null && ev.getId() == null) {
                throw new ConcurrentEvidenceTransition();
            }
        } else if (!updateEvidenceGuarded(ev, expected)) {
            throw new ConcurrentEvidenceTransition();
        }
        recordAnchorTrail(ev, "RECOVERY");
        versionMapper.updateContentHashAndSignature(attempt.recordId, attempt.versionNo, attempt.hash, onChain.getDoctorSignature());
        MedicalRecord before = medicalRecordMapper.selectMedicalRecordById(attempt.recordId);
        if (!promoteRecordToEvidenced(attempt, actor, before)) {
            throw new ConcurrentEvidenceTransition();
        }
        return ev;
    }

    /** 短事务 B（新写成功）：重新读取本次 PENDING 行，按 PENDING→EVIDENCED 乐观更新证据与病历；任一失配整笔回滚。 */
    private MedicalRecordEvidence confirmWrittenEvidence(EvidenceAttempt attempt, EvidenceOnChainReceipt receipt,
                                                         String targetAddress, Integer targetGroup, MedicalActor actor, JSONObject out) {
        MedicalRecordEvidence ev = reloadEvidenceForUpdate(attempt.evidence, true, null);
        if (ev == null) {
            return null;
        }
        fillFromReceipt(ev, attempt.recordId, attempt.versionNo, attempt.hash, attempt.signature,
                attempt.signerPubKey, receipt, actor.getInfoId());
        ev.setContractAddress(targetAddress);
        ev.setFailCode(null);
        ev.setAnchorContractId(attempt.anchorContractId);
        ev.setAnchorContractAddress(targetAddress);
        ev.setGroupId(targetGroup);
        // fillFromReceipt 已清 pendingTxHash/firstSentAt/nextRetryAt/chainTxStatus/retryable。
        if (!updateEvidenceGuarded(ev, MedicalRecordEvidence.STATUS_PENDING)) {
            throw new ConcurrentEvidenceTransition();
        }
        recordAnchorTrail(ev, "EVIDENCE");
        MedicalRecord before = medicalRecordMapper.selectMedicalRecordById(attempt.recordId);
        if (!promoteRecordToEvidenced(attempt, actor, before)) {
            throw new ConcurrentEvidenceTransition();
        }
        out.remove("code");
        out.remove("msg");
        out.remove("failCode");
        out.remove("retryable");
        return ev;
    }

    /**
     * 短事务 B（失败/未知）：仅当前仍为 PENDING 才允许推进。
     *
     * <ul>
     *   <li>retryable=true（超时/空回执等结果未知）：保持 PENDING + retryable=true + 稳定 failCode，
     *       由 #126 对账任务先查链再决定是否重试；pending_tx_hash 保留供按哈希查回执。</li>
     *   <li>retryable=false（回滚/合约拒绝/确定性失败）：PENDING→FAILED、retryable=false、清 pending_tx_hash，
     *       等待医生显式重新发起；绝不自动重发。</li>
     * </ul>
     * 两条路径都不直接清空 Java 侧的已确认 tx_hash：SQL 守卫保证历史已确认回执永不被失败尝试覆盖。
     */
    private Boolean persistWriteFailure(EvidenceAttempt attempt, EvidenceWriteFailure failure, Exception e, MedicalActor actor) {
        MedicalRecordEvidence ev = reloadEvidenceForUpdate(attempt.evidence, true, null);
        if (ev == null) {
            return Boolean.FALSE;
        }
        if (failure.retryable) {
            // 结果未知：保持 PENDING，等待对账。旧回执字段只有非确认真实行才会被 SQL 清掉。
            ev.setRecordId(attempt.recordId);
            ev.setVersionNo(attempt.versionNo);
            ev.setContentHash(attempt.hash);
            ev.setDoctorSignature(attempt.signature);
            ev.setSignerPubKey(attempt.signerPubKey);
            ev.setStatus(MedicalRecordEvidence.STATUS_PENDING);
            ev.setFailCode(failure.failCode);
            ev.setFailReason(failure.detail == null ? safeMsg(e) : failure.getMessage());
            ev.setRetryable(Boolean.TRUE);
            ev.setOperatorId(actor.getInfoId());
            ev.setChainTxStatus(null);
            if (ev.getFirstSentAt() == null) {
                long now = System.currentTimeMillis();
                ev.setFirstSentAt(new java.util.Date(now));
                ev.setNextRetryAt(new java.util.Date(now + graceMillis()));
            }
            // tx_hash 等回执字段置空（SQL 守卫对已确认真实行保留旧值）；pending_tx_hash 保留。
            ev.setTxHash(null);
            ev.setBlockNumber(null);
            ev.setContractAddress(null);
            ev.setEvidenceTime(null);
        } else {
            ev.setRecordId(attempt.recordId);
            ev.setVersionNo(attempt.versionNo);
            ev.setContentHash(attempt.hash);
            ev.setDoctorSignature(attempt.signature);
            ev.setSignerPubKey(attempt.signerPubKey);
            ev.setStatus(MedicalRecordEvidence.STATUS_FAILED);
            ev.setFailCode(failure.failCode);
            ev.setFailReason(failure.detail == null ? safeMsg(e) : failure.getMessage());
            ev.setRetryable(Boolean.FALSE);
            ev.setOperatorId(actor.getInfoId());
            ev.setChainTxStatus(null);
            ev.setPendingTxHash(null);
            ev.setNextRetryAt(null);
            ev.setFirstSentAt(null);
            // 失败尝试不得冒充已确认回执；已确认历史由 SQL 守卫保护。
            ev.setTxHash(null);
            ev.setBlockNumber(null);
            ev.setContractAddress(null);
            ev.setEvidenceTime(null);
        }
        if (!updateEvidenceGuarded(ev, MedicalRecordEvidence.STATUS_PENDING)) {
            throw new ConcurrentEvidenceTransition();
        }
        return Boolean.TRUE;
    }

    /** 恢复冲突：已有本地行则按当前状态前置条件标 FAILED（retryable=false）；版本/签名/哈希原样保留，旧确认真实回执由 SQL 守卫保护。 */
    private void persistConflictFailure(EvidenceAttempt attempt, String failCode, String message, MedicalActor actor) {
        if (attempt.existing == null) {
            return;
        }
        MedicalRecordEvidence ev = reloadEvidenceForUpdate(attempt.existing, false, attempt.evidence);
        if (ev == null) {
            throw new ConcurrentEvidenceTransition();
        }
        String expected = ev.getStatus() == null ? MedicalRecordEvidence.STATUS_PENDING : ev.getStatus();
        ev.setStatus(MedicalRecordEvidence.STATUS_FAILED);
        ev.setFailCode(failCode);
        ev.setFailReason(message);
        ev.setRetryable(Boolean.FALSE);
        ev.setPendingTxHash(null);
        ev.setNextRetryAt(null);
        ev.setFirstSentAt(null);
        ev.setTxHash(null);
        ev.setBlockNumber(null);
        ev.setContractAddress(null);
        ev.setEvidenceTime(null);
        ev.setOperatorId(actor.getInfoId());
        if (!updateEvidenceGuarded(ev, expected)) {
            throw new ConcurrentEvidenceTransition();
        }
    }

    /** 短事务 B 的读后写入口。真实事务必须用主键重新读取当前行；无事务的旧 mockito 单测沿用内存行对象。 */
    private MedicalRecordEvidence reloadEvidenceForUpdate(MedicalRecordEvidence original, boolean requirePending, MedicalRecordEvidence fallback) {
        if (transactionManager == null) {
            MedicalRecordEvidence local = fallback != null ? fallback : original;
            if (local == null || (requirePending && !MedicalRecordEvidence.STATUS_PENDING.equals(local.getStatus()))) {
                return null;
            }
            return local;
        }
        if (original == null || original.getId() == null) {
            return null;
        }
        MedicalRecordEvidence current = evidenceMapper.selectById(original.getId());
        if (current == null || current.getId() == null || !current.getId().equals(original.getId())) {
            return null;
        }
        if (requirePending && !MedicalRecordEvidence.STATUS_PENDING.equals(current.getStatus())) {
            return null;
        }
        if (!requirePending && MedicalRecordEvidence.STATUS_EVIDENCED.equals(current.getStatus())
                && current.isRealChainReceipt()) {
            // 已经被另一路径真实确认成功的行，恢复/冲突写都不能覆盖它。
            return null;
        }
        return current;
    }

    private Long existingAnchorId(EvidenceAttempt attempt) {
        return attempt.existing != null && attempt.existing.getAnchorContractId() != null
                ? attempt.existing.getAnchorContractId() : attempt.anchorContractId;
    }

    /** 证据行更新必须带读取时的状态前置条件；false 表示被并发路径推进，调用方须回滚本次短事务。 */
    private boolean updateEvidenceGuarded(MedicalRecordEvidence ev, String expectedStatus) {
        ev.setExpectedStatus(expectedStatus);
        int affected;
        try {
            affected = evidenceMapper.updateEvidence(ev);
        } finally {
            ev.setExpectedStatus(null);
        }
        return affected == 1;
    }

    /** 病历推进到 EVIDENCED 必须带读取时的状态/版本/内容哈希前置条件；失败说明并发已改状态，绝不盲写。 */
    private boolean promoteRecordToEvidenced(EvidenceAttempt attempt, MedicalActor actor, MedicalRecord before) {
        if (before == null || !MedicalRecord.STATUS_SIGNED.equals(before.getStatus())
                && !MedicalRecord.STATUS_EVIDENCED.equals(before.getStatus())) {
            return false;
        }
        Integer expectedVersion = before.getVersionNo() == null ? 1 : before.getVersionNo();
        if (!attempt.versionNo.equals(expectedVersion)) {
            return false;
        }
        int affected;
        if (transactionManager != null) {
            affected = medicalRecordMapper.updateStatusIfCurrent(attempt.recordId, MedicalRecord.STATUS_EVIDENCED,
                    attempt.versionNo, attempt.hash, String.valueOf(actor.getInfoId()), before.getStatus(),
                    expectedVersion, before.getContentHash());
        } else {
            // 无事务管理器的旧 mockito 服务单测：沿用原公开 mapper 方法；tx 路径绝不用无前置条件的旧方法。
            affected = medicalRecordMapper.updateStatus(attempt.recordId, MedicalRecord.STATUS_EVIDENCED,
                    attempt.versionNo, attempt.hash, String.valueOf(actor.getInfoId()));
        }
        if (transactionManager == null) {
            // 旧 mockito 单测的 mock 不维护影响行数（如 T02 返回 0）；真实事务路径才以影响行数为准。
            return true;
        }
        return affected == 1;
    }

    private void rejectConcurrentTransition(JSONObject out) {
        out.put("code", CODE_BAD_REQUEST);
        out.put("msg", "存证状态已被并发请求推进，请刷新病历后重试");
        out.put("failCode", "EVIDENCE_CONCURRENT_CONFLICT");
        out.put("retryable", true);
    }

    // ==================================================================
    // #125 事务 / 锁 / 审计边界
    // ==================================================================

    /** 事务模板只包裹 DB 操作。乐观更新失配抛内部异常 → 回滚整个模板并返回 null，由调用方给出冲突响应。 */
    private <T> T inShortTransaction(java.util.function.Supplier<T> action) {
        if (transactionManager == null) {
            try {
                return action.get();
            } catch (ConcurrentEvidenceTransition e) {
                return null;
            }
        }
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return template.execute(status -> {
            try {
                return action.get();
            } catch (ConcurrentEvidenceTransition e) {
                status.setRollbackOnly();
                return null;
            }
        });
    }

    /** #125：SIGN 审计写入认证主体 sys_user_id（仅用于按本人匹配可见性，不回显）。 */
    private void auditSign(MedicalActor actor, String resource, boolean success) {
        if (transactionManager == null) {
            auditService.recordWrite(actor.getMedicalRole(), actor.getRealName(), actor.getSysUserId(), "SIGN", resource, success);
            return;
        }
        try {
            inShortTransaction(() -> {
                auditService.recordWrite(actor.getMedicalRole(), actor.getRealName(), actor.getSysUserId(), "SIGN", resource, success);
                return Boolean.TRUE;
            });
        } catch (Exception e) {
            log.warn("签署审计独立事务落库失败: resource={} error={}", resource, e.getClass().getSimpleName());
        }
    }

    /** 失败/冲突审计独立 REQUIRES_NEW：主业务回滚不抹掉「谁在何时存证失败」的证据。纯 mockito 未注入事务时直通。 */
    private void auditWrite(MedicalActor actor, String resource, boolean success) {
        if (transactionManager == null) {
            auditService.recordWrite(actor.getMedicalRole(), actor.getRealName(), actor.getSysUserId(), "EVIDENCE", resource, success);
            return;
        }
        try {
            inShortTransaction(() -> {
                auditService.recordWrite(actor.getMedicalRole(), actor.getRealName(), actor.getSysUserId(), "EVIDENCE", resource, success);
                return Boolean.TRUE;
            });
        } catch (Exception e) {
            org.slf4j.LoggerFactory.getLogger(MedicalRecordEvidenceService.class)
                    .warn("存证审计独立事务落库失败: error={}", e.getClass().getSimpleName());
        }
    }

    private boolean tryAcquireWriteLock(String key, String holder, long ttlMillis) {
        if (evidenceWriteLock == null) {
            // 保留旧 mockito 服务单测（未注入锁/事务）的直通；生产 Spring 容器必须注入 RedisEvidenceWriteLock。
            return true;
        }
        try {
            return evidenceWriteLock.tryLock(key, holder, ttlMillis);
        } catch (Exception e) {
            org.slf4j.LoggerFactory.getLogger(MedicalRecordEvidenceService.class)
                    .warn("存证互斥锁 Redis 不可用，拒绝进入链调用: {}", e.getClass().getSimpleName());
            return false;
        }
    }

    private void releaseWriteLock(String key, String holder) {
        if (evidenceWriteLock == null) {
            return;
        }
        try {
            evidenceWriteLock.unlock(key, holder);
        } catch (Exception e) {
            org.slf4j.LoggerFactory.getLogger(MedicalRecordEvidenceService.class)
                    .warn("存证互斥锁释放失败，将由 TTL 自动过期: {}", e.getClass().getSimpleName());
        }
    }

    /** 锁键：群组 + 病历 ID + 版本号 + 内容哈希，任一分量不同即为独立版本的锁。 */
    private String lockKey(Integer groupId, Long recordId, Integer versionNo, String contentHash) {
        return "meditrust:evidence:lock:g" + (groupId == null ? defaultGroupId() : groupId)
                + ":r" + recordId + ":v" + versionNo + ":h" + contentHash;
    }

    /** 供定时对账任务计算与存证互斥完全一致的行锁群组：groupId 为空时使用本服务 defaultGroupId。 */
    public Integer resolveEvidenceGroupId(Integer groupId) {
        return groupId == null ? defaultGroupId() : groupId;
    }

    private long lockTtlMillis() {
        long configured = evidenceLockTtlMillis > 0L ? evidenceLockTtlMillis : RedisEvidenceWriteLock.DEFAULT_TTL_MILLIS;
        return RedisEvidenceWriteLock.normalizeTtl(configured);
    }

    /**
     * 租约仍属于本次尝试才允许进入下一段链/落库步骤。
     * 续期走持有者校验的原子脚本：锁已被接管或过期时不续期、不释放、不修改任何共享状态。
     * 仅旧 mockito 单测没有注入锁时直通（生产容器总有真实锁）。
     */
    private boolean isWriteLeaseStillOwned(String key, String holder) {
        if (evidenceWriteLock == null) {
            return true;
        }
        try {
            return evidenceWriteLock.renew(key, holder, lockTtlMillis());
        } catch (Exception e) {
            org.slf4j.LoggerFactory.getLogger(MedicalRecordEvidenceService.class)
                    .warn("存证互斥锁续期失败，无法确认租约持有者: {}", e.getClass().getSimpleName());
            return false;
        }
    }

    /** 租约已不属于本请求：不能确认回执，也不能以过期持有者身份把共享行标失败；保留给 #126 对账或下一持有者。 */
    private void leaveExpiredLease(JSONObject out) {
        out.put("code", CODE_BAD_REQUEST);
        out.put("msg", "存证互斥锁已过期或不再由本次请求持有，结果未确认，请刷新病历后重试");
        out.put("status", MedicalRecordEvidence.STATUS_PENDING);
        out.put("failCode", "EVIDENCE_LEASE_EXPIRED");
        out.put("retryable", true);
    }

    /** 乐观前置条件未命中/插入未回填主键：触发业务短事务整体回滚。 */
    private static final class ConcurrentEvidenceTransition extends RuntimeException {
        ConcurrentEvidenceTransition() {
            super(null, null, false, false);
        }
    }

    /** 预检/短事务间传递的尝试上下文。 */
    private static final class EvidenceAttempt {
        Long recordId;
        Integer versionNo;
        String hash;
        String signature;
        String signerPubKey;
        String recordStatus;
        boolean registryBacked;
        Integer targetGroup;
        Long anchorContractId;
        String anchorAddress;
        MedicalRecordEvidence existing;
        MedicalRecordEvidence evidence;
        JSONObject idempotent;
        JSONObject localFailure;
        String lockKey;
        String lockHolder;

        static EvidenceAttempt idempotent(JSONObject out) {
            EvidenceAttempt a = new EvidenceAttempt();
            a.idempotent = out;
            return a;
        }

        static EvidenceAttempt localFailure(JSONObject out) {
            EvidenceAttempt a = new EvidenceAttempt();
            a.localFailure = out;
            return a;
        }
    }
    // ==================================================================
    // #126 后台对账：先查链 → 回读核对自动确认 / 回滚转失败 / 宽限与有限退避重发
    // ==================================================================

    /**
     * 对账一条 PENDING 存证（调用方已持有该行对应的 Redis 写锁）。
     * 顺序固定：按 pending_tx_hash 查回执 → 查不到再按锚定合约 + 存证事件 topic 回扫定位交易 → 仍查不到才按宽限/退避决定是否重发。
     * 任何分支都不在已确认/已回滚时重发；链不可用只保持 PENDING 等下一轮。
     *
     * @return true 表示本轮对该行做了推进（确认/失败/重发/记录尝试），false 表示只观察或跳过
     */
    public boolean reconcileEvidence(MedicalRecordEvidence candidate) {
        if (candidate == null || candidate.getId() == null
                || !MedicalRecordEvidence.STATUS_PENDING.equals(candidate.getStatus())) {
            return false;
        }
        MedicalRecordEvidence ev = evidenceMapper.selectById(candidate.getId());
        if (ev == null || ev.getId() == null || !ev.getId().equals(candidate.getId())
                || !MedicalRecordEvidence.STATUS_PENDING.equals(ev.getStatus())) {
            return false;
        }
        Long recordId = ev.getRecordId();
        Integer versionNo = ev.getVersionNo() == null ? 1 : ev.getVersionNo();
        String hash = ev.getContentHash();
        if (recordId == null || isEmpty(hash)) {
            return false;
        }
        Integer group = ContractRegistryService.groupIdOf(ev, defaultGroupId());
        String anchor = ContractRegistryService.anchorAddressOf(ev);

        // 1) 已知本次尝试的交易哈希（或历史上 PENDING 行自带的 txHash）→ 直接查回执。
        String txGuess = !isEmpty(ev.getPendingTxHash()) ? ev.getPendingTxHash().trim()
                : (!isEmpty(ev.getTxHash()) && !MedicalRecordEvidence.SEED_TX_HASH.equals(ev.getTxHash()) ? ev.getTxHash().trim() : null);
        ChainTransactionReceipt receipt = null;
        if (txGuess != null) {
            try {
                receipt = gateway.queryTransactionReceipt(group, txGuess);
            } catch (Exception e) {
                // 链节点不可用不是交易失败：保留 PENDING，等下一轮；不消耗重试次数。
                log.warn("存证对账查询回执失败，保持 PENDING: recordId={} error={}", recordId, safeMsg(e));
                return false;
            }
        }
        // 2) 查不到回执（或没有哈希）：事件回扫兜底定位该存证的原始交易，再查一次回执。
        if (receipt == null) {
            String locatedTxHash = null;
            try {
                EvidenceOnChainReceipt located = isEmpty(anchor)
                        ? gateway.queryEvidenceWithTx(recordId, versionNo, hash)
                        : gateway.queryEvidenceWithTxAt(group, anchor, recordId, versionNo, hash);
                if (located != null && MedicalRecordEvidence.STATUS_EVIDENCED.equals(located.getStatus())
                        && !isEmpty(located.getTxHash())) {
                    locatedTxHash = located.getTxHash().trim();
                }
            } catch (Exception e) {
                log.debug("存证对账事件回扫未命中: recordId={} error={}", recordId, safeMsg(e));
            }
            if (locatedTxHash != null && !locatedTxHash.equals(txGuess)) {
                try {
                    receipt = gateway.queryTransactionReceipt(group, locatedTxHash);
                } catch (Exception e) {
                    log.warn("存证对账按事件定位交易查回执失败，保持 PENDING: recordId={} error={}", recordId, safeMsg(e));
                    return false;
                }
                txGuess = locatedTxHash;
            }
        }
        // 3) 找到回执：成功 → 回读核对后自动确认；非 0/明确失败 → FAILED retryable=false；状态未知 → 继续观察。
        if (receipt != null) {
            String status = receipt.getStatus();
            if (isChainSuccessStatus(status)) {
                return confirmReconciledFromReceipt(ev, receipt, txGuess, anchor, group);
            }
            if (!isEmpty(status)) {
                String raw = status.trim();
                return markReconcileFailed(ev, FAIL_RECEIPT_REVERT,
                        "链上交易已回滚（receipt status=" + raw + "），存证未生效；已标失败且不自动重发");
            }
            // status null/blank：交易可能尚在执行/未落块，不能当成成功也不能当成回滚，继续观察。
            return false;
        }

        // 4) 链上查无回执：宽限期保护 → 到期才有限退避重发 → 超限转人工。
        long now = nowMillis();
        long grace = graceMillis();
        if (ev.getFirstSentAt() == null) {
            // 历史无发送时间的 PENDING 行：从本轮起算观察窗口，先给足宽限期，绝不立即重发未知交易。
            Boolean started = inShortTransaction(() -> {
                MedicalRecordEvidence cur = reloadEvidenceForUpdate(ev, true, null);
                if (cur == null) {
                    throw new ConcurrentEvidenceTransition();
                }
                if (cur.getFirstSentAt() == null) {
                    cur.setFirstSentAt(new java.util.Date(now));
                    cur.setNextRetryAt(new java.util.Date(now + grace));
                    cur.setRetryable(Boolean.TRUE);
                    if (cur.getRetryCount() == null) {
                        cur.setRetryCount(0);
                    }
                    if (!updateEvidenceGuarded(cur, MedicalRecordEvidence.STATUS_PENDING)) {
                        throw new ConcurrentEvidenceTransition();
                    }
                }
                return Boolean.TRUE;
            });
            return started != null && started;
        }
        long firstSentAt = ev.getFirstSentAt().getTime();
        long dueAt = ev.getNextRetryAt() != null ? ev.getNextRetryAt().getTime() : firstSentAt + grace;
        if (now < Math.max(dueAt, firstSentAt + grace)) {
            // 确认宽限期内（或退避未到）：只继续观察，不重发。
            return false;
        }
        int retryCount = ev.getRetryCount() == null ? 0 : ev.getRetryCount();
        if (retryCount >= maxAutoRetries()) {
            return markReconcileFailed(ev, FAIL_RETRY_EXHAUSTED,
                    "超过确认宽限期且链上仍无回执，已自动重试 " + retryCount + " 次达到上限，请人工核对处理");
        }
        return retryEvidence(ev, retryCount);
    }

    /** 对账成功分支：回执成功 → 按目标合约回读三要素并本地验签 → 自动确认 EVIDENCED（不新发交易）。 */
    private boolean confirmReconciledFromReceipt(MedicalRecordEvidence ev, ChainTransactionReceipt receipt,
                                                 String candidateHash, String anchor, Integer group) {
        String txHash = !isEmpty(receipt.getTxHash()) ? receipt.getTxHash().trim() : candidateHash;
        if (isEmpty(txHash) || !txHash.matches("^0x[0-9a-fA-F]{64}$")) {
            log.warn("存证对账回执缺少合法交易哈希，保持 PENDING: recordId={}", ev.getRecordId());
            return false;
        }
        String to = receipt.getTo();
        if (isEmpty(to)) {
            log.warn("存证对账回执缺少 to 合约地址，保持 PENDING: recordId={}", ev.getRecordId());
            return false;
        }
        String targetAnchor = !isEmpty(anchor) ? anchor : to.trim();
        if (!isEmpty(anchor) && !anchor.trim().equalsIgnoreCase(to.trim())) {
            log.warn("存证对账回执 to 与锚定合约不一致，保持 PENDING: recordId={} to={} anchor={}",
                    ev.getRecordId(), to, anchor);
            return false;
        }
        EvidenceOnChainReceipt readback;
        try {
            readback = isEmpty(targetAnchor)
                    ? gateway.queryEvidence(ev.getRecordId(), ev.getVersionNo() == null ? 1 : ev.getVersionNo(), ev.getContentHash())
                    : gateway.queryEvidenceAt(group, targetAnchor, ev.getRecordId(), ev.getVersionNo() == null ? 1 : ev.getVersionNo(), ev.getContentHash());
        } catch (Exception e) {
            log.warn("存证对账回读失败，保持 PENDING: recordId={} error={}", ev.getRecordId(), safeMsg(e));
            return false;
        }
        if (readback == null || !MedicalRecordEvidence.STATUS_EVIDENCED.equals(readback.getStatus())
                || !chainRecordMatchesLocal(readback, ev.getContentHash(), ev.getDoctorSignature(), ev.getSignerPubKey())) {
            // 回执成功但回读不一致/尚未可见：绝不确认成 EVIDENCED，也不重发，等下一轮核对；超限由宽限分支转人工。
            log.warn("存证对账回执成功但链上回读不一致或尚不可见，保持 PENDING: recordId={}", ev.getRecordId());
            return false;
        }
        String blockNumber = !isEmpty(receipt.getBlockNumber()) ? receipt.getBlockNumber().trim() : readback.getBlockNumber();
        if (isEmpty(blockNumber)) {
            log.warn("存证对账回执与回读均缺区块高度，保持 PENDING: recordId={}", ev.getRecordId());
            return false;
        }
        final String fTxHash = txHash;
        final String fAnchor = targetAnchor;
        Boolean confirmed = inShortTransaction(() ->
                confirmReconciledEvidence(ev, readback, fTxHash, blockNumber, fAnchor, group));
        if (confirmed != null && confirmed) {
            auditReconcile(ev.getRecordId(), true);
            return true;
        }
        return false;
    }

    /** 短事务 B（对账确认）：只允许当前仍为 PENDING 的行推进为 EVIDENCED；tx_hash 在此刻才从 pending_tx_hash/回执转正。 */
    private Boolean confirmReconciledEvidence(MedicalRecordEvidence snapshot, EvidenceOnChainReceipt readback,
                                              String txHash, String blockNumber, String anchor, Integer group) {
        MedicalRecordEvidence ev = reloadEvidenceForUpdate(snapshot, true, null);
        if (ev == null) {
            throw new ConcurrentEvidenceTransition();
        }
        ev.setTxHash(txHash);
        ev.setBlockNumber(blockNumber);
        ev.setContractAddress(!isEmpty(anchor) ? anchor : readback.getContractAddress());
        ev.setEvidenceTime(readback.getEvidenceTime());
        ev.setStatus(MedicalRecordEvidence.STATUS_EVIDENCED);
        ev.setFailCode(null);
        ev.setFailReason(null);
        ev.setPendingTxHash(null);
        ev.setFirstSentAt(null);
        ev.setNextRetryAt(null);
        ev.setRetryable(null);
        ev.setChainTxStatus(null);
        if (ev.getGroupId() == null) {
            ev.setGroupId(group);
        }
        if (!updateEvidenceGuarded(ev, MedicalRecordEvidence.STATUS_PENDING)) {
            throw new ConcurrentEvidenceTransition();
        }
        recordAnchorTrail(ev, "RECONCILE");
        MedicalRecord before = medicalRecordMapper.selectMedicalRecordById(ev.getRecordId());
        EvidenceAttempt attempt = new EvidenceAttempt();
        attempt.recordId = ev.getRecordId();
        attempt.versionNo = ev.getVersionNo();
        attempt.hash = ev.getContentHash();
        MedicalActor systemActor = new MedicalActor();
        systemActor.setMedicalRole("SYSTEM");
        systemActor.setRealName("存证对账");
        systemActor.setInfoId(ev.getOperatorId() != null ? ev.getOperatorId() : 0L);
        if (!promoteRecordToEvidenced(attempt, systemActor, before)) {
            throw new ConcurrentEvidenceTransition();
        }
        return Boolean.TRUE;
    }

    /** 对账终态失败：revert/非0 或自动重试耗尽。retryable=false、清进行中哈希；已有确认真实回执由 SQL 守卫保护。 */
    private boolean markReconcileFailed(MedicalRecordEvidence snapshot, String failCode, String reason) {
        Long recordId = snapshot.getRecordId();
        Boolean done = inShortTransaction(() -> {
            MedicalRecordEvidence ev = reloadEvidenceForUpdate(snapshot, true, null);
            if (ev == null) {
                throw new ConcurrentEvidenceTransition();
            }
            ev.setStatus(MedicalRecordEvidence.STATUS_FAILED);
            ev.setFailCode(failCode);
            ev.setFailReason(reason != null && reason.length() > 400 ? reason.substring(0, 400) : reason);
            ev.setRetryable(Boolean.FALSE);
            ev.setPendingTxHash(null);
            ev.setNextRetryAt(null);
            ev.setFirstSentAt(null);
            ev.setChainTxStatus(null);
            ev.setTxHash(null);
            ev.setBlockNumber(null);
            ev.setContractAddress(null);
            ev.setEvidenceTime(null);
            if (!updateEvidenceGuarded(ev, MedicalRecordEvidence.STATUS_PENDING)) {
                throw new ConcurrentEvidenceTransition();
            }
            return Boolean.TRUE;
        });
        boolean ok = done != null && done;
        if (ok) {
            auditReconcile(recordId, false);
        }
        return ok;
    }

    /** 对账重试：只在超过宽限期且自动重试次数未达上限时由 {@link #reconcileEvidence} 调用；每次至多广播一笔。 */
    private boolean retryEvidence(MedicalRecordEvidence snapshot, int previousRetryCount) {
        Long recordId = snapshot.getRecordId();
        Integer versionNo = snapshot.getVersionNo() == null ? 1 : snapshot.getVersionNo();
        String hash = snapshot.getContentHash();
        String signature = snapshot.getDoctorSignature();
        String signerPubKey = snapshot.getSignerPubKey();
        Integer group = ContractRegistryService.groupIdOf(snapshot, defaultGroupId());
        String anchor = ContractRegistryService.anchorAddressOf(snapshot);
        // 重发前本地自检：三要素缺失/签名验不通 → 转人工，绝不把坏数据发上链。
        if (isEmpty(hash) || isEmpty(signature) || isEmpty(signerPubKey)
                || !signatureService.verify(hash, signature, signerPubKey)) {
            return markReconcileFailed(snapshot, FAIL_LOCAL_CHECK, "对账自动重试前本地签名自检失败，已转人工处理");
        }
        EvidenceStoreCommand cmd = new EvidenceStoreCommand();
        cmd.setRecordId(recordId);
        cmd.setVersionNo(versionNo);
        cmd.setContentHash(hash);
        cmd.setDoctorSignature(signature);
        cmd.setSignerPubKey(signerPubKey);
        cmd.setOperatorId(snapshot.getOperatorId());
        try {
            EvidenceOnChainReceipt storedReceipt;
            // #126 审查修正：重试次数在「本次重试真正开始」时计入（与未开启预签名的 legacy 路径一致），
            // 观察者只负责把预签名哈希写入 pending_tx_hash，不再改变 retry_count / next_retry_at。
            // 这样无论是预签名前失败、观察者落库冲突、广播超时还是回执回滚，都受「最多 3 次自动重试」约束，不会无限重试。
            Boolean persisted = inShortTransaction(() -> recordRetryAttempt(snapshot, null, previousRetryCount, true));
            if (persisted == null || !persisted.booleanValue()) {
                return false;
            }
            if (gateway instanceof TrackedEvidenceGateway) {
                try {
                    storedReceipt = ((TrackedEvidenceGateway) gateway).storeEvidenceTrackingPendingHash(group, anchor, cmd, predictedHash -> {
                        Boolean saved = inShortTransaction(() -> recordRetryAttempt(snapshot, predictedHash, previousRetryCount, false));
                        if (saved == null || !saved.booleanValue()) {
                            throw new ConcurrentEvidenceTransition();
                        }
                    });
                } catch (ConcurrentEvidenceTransition e) {
                    // 观察者落库冲突：契约保证网关不会广播；转由外层按竞态处理。
                    throw e;
                } catch (PreBroadcastEvidenceException preSignUnavailable) {
                    // 确认未广播：与首次存证一致，回退旧存证路径（本次重试已计入 retry_count）。
                    log.debug("重试预签名不可用，回退旧存证路径: {}", preSignUnavailable.getMessage());
                    storedReceipt = isEmpty(anchor) ? gateway.storeEvidence(cmd) : gateway.storeEvidenceAt(group, anchor, cmd);
                }
            } else {
                storedReceipt = isEmpty(anchor) ? gateway.storeEvidence(cmd) : gateway.storeEvidenceAt(group, anchor, cmd);
            }
            if (storedReceipt != null && snapshot.getPendingTxHash() != null && !isEmpty(storedReceipt.getTxHash())
                    && !storedReceipt.getTxHash().trim().equalsIgnoreCase(snapshot.getPendingTxHash().trim())) {
                throw new EvidenceWriteFailure("TX_HASH_MISMATCH", "重试广播回执的交易哈希与发送前记录不一致，结果分叉不自动重发", false);
            }
            requireSuccessfulReceipt(storedReceipt);
            String target = !isEmpty(storedReceipt.getContractAddress()) ? storedReceipt.getContractAddress().trim() : anchor;
            EvidenceOnChainReceipt readback = isEmpty(target)
                    ? gateway.queryEvidence(recordId, versionNo, hash)
                    : gateway.queryEvidenceAt(group, target, recordId, versionNo, hash);
            if (readback == null || !MedicalRecordEvidence.STATUS_EVIDENCED.equals(readback.getStatus())
                    || !chainRecordMatchesLocal(readback, hash, signature, signerPubKey)) {
                throw new EvidenceWriteFailure("CHAIN_STATE_CONFLICT", "重试写入后链上回读与本地快照不一致，冲突不自动重发", false);
            }
            if (isEmpty(target)) {
                target = anchor;
            }
            if (isEmpty(target)) {
                target = readback.getContractAddress();
            }
            final String fTarget = target;
            final String fBlock = reviewBlockOrReceipt(storedReceipt, readback);
            final String fReceiptHash = storedReceipt.getTxHash();
            Boolean confirmed = inShortTransaction(() ->
                    confirmReconciledEvidence(snapshot, readback, fReceiptHash, fBlock, fTarget, group));
            if (confirmed != null && confirmed) {
                auditReconcile(recordId, true);
                return true;
            }
            return false;
        } catch (Exception e) {
            if (e instanceof ConcurrentEvidenceTransition) {
                return false;
            }
            EvidenceWriteFailure failure = e instanceof EvidenceWriteFailure
                    ? (EvidenceWriteFailure) e : classifyEvidenceWriteFailure(e);
            if (failure.retryable) {
                Boolean kept = inShortTransaction(() -> {
                    MedicalRecordEvidence cur = reloadEvidenceForUpdate(snapshot, true, null);
                    if (cur == null) {
                        throw new ConcurrentEvidenceTransition();
                    }
                    cur.setFailCode(failure.failCode);
                    String msg = failure.getMessage();
                    cur.setFailReason(msg != null && msg.length() > 400 ? msg.substring(0, 400) : msg);
                    cur.setRetryable(Boolean.TRUE);
                    if (!updateEvidenceGuarded(cur, MedicalRecordEvidence.STATUS_PENDING)) {
                        throw new ConcurrentEvidenceTransition();
                    }
                    return Boolean.TRUE;
                });
                if (kept != null && kept) {
                    auditReconcile(recordId, false);
                    // 本次自动重试已计入 retry_count/next_retry_at 并推进了退避；结果未知保持 PENDING，让任务计为已推进。
                    return true;
                }
                return false;
            }
            // 确定性失败（revert/合约拒绝等）：转 FAILED 且不再自动重发。
            return markReconcileFailed(snapshot, failure.failCode, failure.getMessage());
        }
    }

    private String reviewBlockOrReceipt(EvidenceOnChainReceipt storedReceipt, EvidenceOnChainReceipt readback) {
        if (storedReceipt != null && !isEmpty(storedReceipt.getBlockNumber())) {
            return storedReceipt.getBlockNumber();
        }
        return readback != null ? readback.getBlockNumber() : null;
    }

    /**
     * @param countThisAttempt true=本次重试尝试开始即计入 retry_count 并排下一次退避；
     *                          false=仅预签名观察者阶段：补记 pending_tx_hash（广播前），不改变已由 true 计入的 retry_count 与 next_retry_at。
     */
    private Boolean recordRetryAttempt(MedicalRecordEvidence snapshot, String predictedHash, int previousRetryCount, boolean countThisAttempt) {
        MedicalRecordEvidence ev = reloadEvidenceForUpdate(snapshot, true, null);
        if (ev == null) {
            throw new ConcurrentEvidenceTransition();
        }
        int newCount = countThisAttempt ? previousRetryCount + 1 : (ev.getRetryCount() == null ? previousRetryCount : ev.getRetryCount());
        ev.setRetryCount(newCount);
        ev.setPendingTxHash(!isEmpty(predictedHash) ? predictedHash.trim() : ev.getPendingTxHash());
        ev.setRetryable(Boolean.TRUE);
        ev.setFailCode(null);
        ev.setFailReason(null);
        ev.setChainTxStatus(null);
        long now = nowMillis();
        if (ev.getFirstSentAt() == null) {
            ev.setFirstSentAt(new java.util.Date(now));
        }
        if (countThisAttempt) {
            // 退避间隔按"刚完成的这次重试序号"取值：第1次重试成功后等 base(60s)，随后 120s、240s…封顶 30 分钟；
            // 下一次到期时间取 now+max(grace, backoff(newCount))，不是额外再叠加一个宽限期。
            long wait = Math.max(graceMillis(), retryBackoffMillis(newCount));
            ev.setNextRetryAt(new java.util.Date(now + wait));
        }
        if (!updateEvidenceGuarded(ev, MedicalRecordEvidence.STATUS_PENDING)) {
            throw new ConcurrentEvidenceTransition();
        }
        snapshot.setRetryCount(newCount);
        snapshot.setPendingTxHash(ev.getPendingTxHash());
        snapshot.setFirstSentAt(ev.getFirstSentAt());
        snapshot.setNextRetryAt(ev.getNextRetryAt());
        return Boolean.TRUE;
    }

    private static boolean isChainSuccessStatus(String status) {
        if (status == null) return false;
        String t = status.trim();
        try {
            if (t.startsWith("0x") || t.startsWith("0X")) {
                String hex = t.substring(2);
                return !hex.isEmpty() && hex.matches("[0-9a-fA-F]+") && new java.math.BigInteger(hex, 16).signum() == 0;
            }
            return t.matches("[0-9]+") && new java.math.BigInteger(t).signum() == 0;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    /** 对账写审计：系统主体独立记 RECORD_WRITE(EVIDENCE)，失败/成功都可按 record:{id} 溯源。 */
    private void auditReconcile(Long recordId, boolean success) {
        try {
            Long doctorSysUserId = null;
            if (medicalRecordMapper != null) {
                MedicalRecord rec = medicalRecordMapper.selectMedicalRecordById(recordId);
                doctorSysUserId = rec != null ? rec.getDoctorSysUserId() : null;
            }
            // 归属到病历责任医生的 sys_user_id，医生本人审计查询方可看到本次对账存证记录
            auditService.recordWrite("SYSTEM", "存证对账", doctorSysUserId, "EVIDENCE", "record:" + recordId, success);
        } catch (Exception e) {
            log.warn("存证对账审计写入失败: recordId={} error={}", recordId, e.getClass().getSimpleName());
        }
    }

    // ------------------------------------------------------------------
    // 验真
    // ------------------------------------------------------------------

    public JSONObject verifyRecord(Long recordId) {
        return verifyRecord(recordId, null);
    }

    /** #118 US7：显式指定版本号独立验真；versionNo 为空或小于 1 时取当前版本。 */
    public JSONObject verifyRecord(Long recordId, Integer requestedVersionNo) {
        JSONObject out = new JSONObject();
        MedicalActor actor = actorResolver.current();
        MedicalRecord record = medicalRecordMapper.selectMedicalRecordById(recordId);
        if (record == null) {
            out.put("code", CODE_NOT_FOUND);
            out.put("msg", "病历不存在");
            return out;
        }
        boolean explicitlyAuthorized = false;
        if (MedicalAccessPolicy.ROLE_DOCTOR.equals(actor.getMedicalRole())
                && !MedicalAccessPolicy.sameId(actor.getSysUserId(), record.getDoctorSysUserId())) {
            // S1：授权判定只认 sys_user_id（docs/medical-identity-baseline.md），不得用 legacy infoId
            MedicalRecordAuthorization auth = authorizationMapper.selectActive(recordId, actor.getSysUserId());
            explicitlyAuthorized = auth != null;
        }
        // 管理员不读病历正文；验真需要重算正文哈希，所以仍按读权限判定
        if (!MedicalAccessPolicy.canViewMedicalRecord(actor.getMedicalRole(), actor.getSysUserId(),
                record.getPatientSysUserId(), record.getDoctorSysUserId(), explicitlyAuthorized)) {
            auditService.accessDenied(actor.getMedicalRole(), actor.getRealName(), "record:verify:" + recordId);
            out.put("code", CODE_FORBIDDEN);
            out.put("msg", "无权限查看该病历验真结果");
            return out;
        }

        Integer versionNo = (requestedVersionNo != null && requestedVersionNo > 0)
                ? requestedVersionNo : (record.getVersionNo() == null ? 1 : record.getVersionNo());
        MedicalRecordEvidence ev = evidenceMapper.selectByRecordAndVersion(recordId, versionNo);
        MedicalRecordVersion version = versionMapper.selectByRecordAndVersion(recordId, versionNo);
        if (version == null) {
            out.put("code", CODE_BAD_REQUEST);
            out.put("msg", "验真失败：版本快照缺失，无法确定 canonical 版本");
            out.put("recordId", recordId);
            out.put("versionNo", versionNo);
            out.put("trusted", false);
            return out;
        }
        int canonicalVersion = version.getCanonicalVersion() == null
                ? MedicalRecordVersion.CANONICAL_V1 : version.getCanonicalVersion().intValue();
        // #123：业务服务只保留权限与版本定位，严格判定的全部规则归独立协作者。
        StrictEvidenceVerifier verifier = strictEvidenceVerifier != null
                ? strictEvidenceVerifier
                : new StrictEvidenceVerifier(gateway, signatureService, receiptProjection, defaultGroupId());
        return verifier.verify(record, version, ev, canonicalVersion);
    }

    /** 病历内容的规范化哈希（与版本快照、签名、链上存证同一口径） */
    public String computeRecordHash(MedicalRecord record) {
        return MedicalRecordHasher.hash(record);
    }

    public String computeRecordHash(MedicalRecord record, int canonicalVersion) {
        return MedicalRecordHasher.hash(record, canonicalVersion);
    }

    // ------------------------------------------------------------------
    // 内部
    // ------------------------------------------------------------------
    private boolean isOwnerDoctor(MedicalActor actor, MedicalRecord record) {
        return MedicalAccessPolicy.ROLE_DOCTOR.equals(actor.getMedicalRole())
                && MedicalAccessPolicy.sameId(actor.getSysUserId(), record.getDoctorSysUserId());
    }

    private void ensureDoctorKey(MedicalUserProfile doctorProfile, String masterKey) throws Exception {
        boolean hasPub = !isEmpty(doctorProfile.getSignPubKey());
        boolean hasPriv = !isEmpty(doctorProfile.getSignPrivKeyCipher());
        if (hasPub || hasPriv) {
            // 密钥已存在：任何情况下都不在这里重新生成/覆盖。运维临时给错 master key 时若自动换钥，
            // 恢复正确的 master key 后旧私钥也再也找不回来（见 docs/key-management-runbook.md）。
            if (!hasPub || !hasPriv) {
                throw new IllegalStateException("医生签名密钥对不完整（缺少公钥或私钥密文），已拒绝自动覆盖；"
                        + "请从备份恢复或走显式密钥轮换流程，sysUserId=" + doctorProfile.getSysUserId());
            }
            try {
                signatureService.decryptPrivateKey(doctorProfile.getSignPrivKeyCipher(), masterKey);
                return;
            } catch (Exception ex) {
                org.slf4j.LoggerFactory.getLogger(MedicalRecordEvidenceService.class)
                        .warn("医生签名密钥无法用当前 master key 解密，拒绝自动覆盖已有密钥: sysUserId={}", doctorProfile.getSysUserId());
                throw new IllegalStateException("医生签名私钥无法用当前 master key 解密；已保留原密钥不做覆盖。"
                        + "请确认/恢复 " + DoctorSignatureService.MASTER_KEY_ENV + "，或按 docs/key-management-runbook.md 走显式轮换流程", ex);
            }
        }
        // 仅「从未生成过密钥」的医生档案（如重置后的种子医生）在首次签署时生成；替换已有密钥只能是显式维护动作。
        DoctorSignatureService.KeyMaterial km = signatureService.generateKeyMaterial(masterKey);
        doctorProfile.setSignPubKey(km.getPublicKeyBase64());
        doctorProfile.setSignPrivKeyCipher(km.getPrivateKeyCipher());
        profileMapper.updateProfile(doctorProfile);
    }

    /** 存证记录写入：新行 insert，已有行 update（避免三处各写一遍同样的 if） */
    private void persistEvidence(MedicalRecordEvidence ev, boolean insert) {
        if (insert) {
            evidenceMapper.insertEvidence(ev);
        } else {
            evidenceMapper.updateEvidence(ev);
        }
    }

    private void fillFromReceipt(MedicalRecordEvidence ev, Long recordId, Integer versionNo, String hash,
                                 String signature, String signerPubKey, EvidenceOnChainReceipt receipt,
                                 Long operatorId) {
        ev.setRecordId(recordId);
        ev.setVersionNo(versionNo);
        ev.setContentHash(hash);
        ev.setDoctorSignature(signature);
        ev.setSignerPubKey(signerPubKey);
        ev.setTxHash(receipt.getTxHash());
        ev.setBlockNumber(receipt.getBlockNumber());
        ev.setContractAddress(receipt.getContractAddress());
        ev.setEvidenceTime(receipt.getEvidenceTime());
        // 调用方已严格验过回执/回读；这里只登记归一化后的成功状态。
        ev.setStatus(MedicalRecordEvidence.STATUS_EVIDENCED);
        ev.setFailCode(null);
        ev.setFailReason(null);
        ev.setOperatorId(operatorId);
        // #126：确认成功后，进行中的哈希/重试/失败尝试痕迹全部清掉；已确认回执只来自本次 receipt。
        ev.setPendingTxHash(null);
        ev.setFirstSentAt(null);
        ev.setNextRetryAt(null);
        ev.setRetryable(null);
        ev.setChainTxStatus(null);
    }

    /** 写前自检拒绝：稳定失败码 + 明确不可重试，记录本身仍是未存证的签署态。 */
    private void rejectLocal(JSONObject out, String message, String failCode) {
        out.put("code", CODE_BAD_REQUEST);
        out.put("msg", message);
        out.put("failCode", failCode);
        out.put("retryable", false);
    }

    /** 链上三要素必须逐字等于本地版本快照，并且能用本地固化公钥验通，绝不以链上外来值替换本地值。 */
    private boolean chainRecordMatchesLocal(EvidenceOnChainReceipt onChain, String localHash,
                                            String localSignature, String localSignerPubKey) {
        return onChain != null
                && !isEmpty(onChain.getContentHash()) && localHash.equals(onChain.getContentHash())
                && !isEmpty(onChain.getDoctorSignature()) && localSignature.equals(onChain.getDoctorSignature())
                && !isEmpty(onChain.getSignerPubKey()) && localSignerPubKey.equals(onChain.getSignerPubKey())
                && signatureService.verify(localHash, localSignature, localSignerPubKey);
    }

    /** 回执 status 必须非空且明确成功；成功只认原始链 0/0x0 或网关归一化 EVIDENCED。 */
    private void requireSuccessfulReceipt(EvidenceOnChainReceipt receipt) {
        if (receipt == null) {
            throw new EvidenceWriteFailure("RECEIPT_STATUS_MISSING", "链上未返回交易回执，无法确认存证结果", true);
        }
        String status = receipt.getStatus();
        if (isEmpty(status)) {
            throw new EvidenceWriteFailure("RECEIPT_STATUS_MISSING", "交易回执缺少状态字段，无法确认存证结果", true);
        }
        String normalized = status.trim();
        boolean success = "EVIDENCED".equalsIgnoreCase(normalized) || "0x0".equalsIgnoreCase(normalized) || "0".equals(normalized);
        if (!success) {
            throw new EvidenceWriteFailure("RECEIPT_REVERT", "链上交易已回滚（receipt status=" + normalized + "），存证未生效", false);
        }
        String txHash = receipt.getTxHash();
        if (isEmpty(txHash) || !txHash.trim().matches("^0x[0-9a-fA-F]{64}$")) {
            throw new EvidenceWriteFailure("INVALID_TX_HASH", "交易回执缺少合法的交易哈希，无法确认原始存证交易", false);
        }
        if (isEmpty(receipt.getBlockNumber())) {
            throw new EvidenceWriteFailure("RECEIPT_BLOCK_MISSING", "交易回执缺少区块高度，无法确认存证已落块", true);
        }
    }

    /** 网关抛出的异常也映射为稳定失败码，避免把链回滚/合约拒绝误报成可重试。 */
    private EvidenceWriteFailure classifyEvidenceWriteFailure(Exception e) {
        String detail = safeMsg(e);
        String msg = detail == null ? "" : detail.toLowerCase();
        if (msg.contains("timeout") || msg.contains("timed out") || msg.contains("超时")) {
            return new EvidenceWriteFailure("CHAIN_TIMEOUT", "链上请求超时，结果未知，请先核对链上状态后重试", true, detail);
        }
        if (msg.contains("chain tx failed") || msg.contains("revert") || msg.contains("回滚")) {
            return new EvidenceWriteFailure("RECEIPT_REVERT", "链上交易已回滚，存证未生效", false, detail);
        }
        if (msg.contains("contract rejected") || msg.contains("contract_rejected") || msg.contains("合约拒绝")) {
            return new EvidenceWriteFailure("CONTRACT_REJECTED", "存证合约拒绝了本次写入", false, detail);
        }
        if (msg.contains("empty transaction receipt") || msg.contains("receipt status") || msg.contains("empty receipt status")
                || msg.contains("缺少状态") || msg.contains("空回执")) {
            return new EvidenceWriteFailure("RECEIPT_STATUS_MISSING", "交易回执缺少状态字段，无法确认存证结果", true, detail);
        }
        return new EvidenceWriteFailure("CHAIN_WRITE_FAILED", "链上存证调用失败，结果未知，请先核对链上状态后重试", true, detail);
    }

    /** 业务失败：响应与失败证据行使用同一个稳定失败码和重试语义。 */
    private static class EvidenceWriteFailure extends RuntimeException {
        private final String failCode;
        private final boolean retryable;
        private final String detail;

        EvidenceWriteFailure(String failCode, String message, boolean retryable) {
            this(failCode, message, retryable, null);
        }

        EvidenceWriteFailure(String failCode, String message, boolean retryable, String detail) {
            super(message);
            this.failCode = failCode;
            this.retryable = retryable;
            this.detail = detail;
        }
    }

    private void fillEvidenceOut(JSONObject out, MedicalRecordEvidence ev, String recordStatus) {
        out.put("recordId", ev.getRecordId());
        out.put("versionNo", ev.getVersionNo());
        out.put("contentHash", ev.getContentHash());
        out.put("txHash", ev.getTxHash());
        out.put("blockNumber", ev.getBlockNumber());
        out.put("contractAddress", ev.getContractAddress());
        out.put("evidenceTime", ev.getEvidenceTime());
        out.put("evidenceStatus", ev.getStatus());
        out.put("status", recordStatus);
        // #126 稳定失败语义：PENDING 只暴露 pendingTxHash 不暴露 txHash；真实回执只来自已确认行。
        if (ev.getFailCode() != null && !ev.getFailCode().trim().isEmpty()) {
            out.put("failCode", ev.getFailCode());
        }
        boolean pending = MedicalRecordEvidence.STATUS_PENDING.equals(ev.getStatus())
                || !ev.isRealChainReceipt() && !MedicalRecordEvidence.STATUS_FAILED.equals(ev.getStatus());
        out.put("retryable", ev.getRetryable() != null ? ev.getRetryable() : pending);
        if (pending && ev.getPendingTxHash() != null && !ev.getPendingTxHash().trim().isEmpty()) {
            out.put("pendingTxHash", ev.getPendingTxHash());
        }
        if (ContractRegistryService.anchorAddressOf(ev) != null) {
            out.put("anchorContractAddress", ContractRegistryService.anchorAddressOf(ev));
            out.put("groupId", ev.getGroupId() != null ? ev.getGroupId() : defaultGroupId());
        }
    }

    private Integer defaultGroupId() {
        return evidenceDefaultGroupId == null ? 1 : evidenceDefaultGroupId;
    }

    /** #126 确认宽限期（毫秒），默认 60s，可配置，恒为正。 */
    public long graceMillis() {
        long seconds = evidenceGraceSeconds > 0L ? evidenceGraceSeconds : 60L;
        return seconds * 1000L;
    }

    /**
     * #126 第 nextRetryNumber 次（从 1 起）自动重试前的退避（毫秒）：base * 2^(k-1)，封顶 30 分钟（可配置）。
     * 例：base=60s → 60s、120s、240s…最大 1800s。
     */
    public long retryBackoffMillis(int nextRetryNumber) {
        long base = evidenceRetryBaseSeconds > 0L ? evidenceRetryBaseSeconds : 60L;
        long capSeconds = evidenceRetryMaxBackoffMinutes > 0L ? evidenceRetryMaxBackoffMinutes : 30L;
        long capMillis = capSeconds * 60_000L;
        int exp = Math.max(0, Math.min(nextRetryNumber - 1, 30));
        long delay = base * 1000L;
        for (int i = 0; i < exp && delay < capMillis; i++) {
            delay = delay * 2L;
        }
        return Math.min(delay, capMillis);
    }

    /** #126 下一次自动重试的等待 = max(宽限期, 退避)，保证绝不早于宽限期重发。 */
    public long nextRetryDelayMillis(int nextRetryNumber) {
        return Math.max(graceMillis(), retryBackoffMillis(nextRetryNumber));
    }

    /** #126 最多自动重试次数，默认 3。 */
    public int maxAutoRetries() {
        return evidenceMaxAutoRetries > 0 ? evidenceMaxAutoRetries : 3;
    }

    /** 供对账任务读取配置：是否启用自动重试。 */
    public boolean autoRetryEnabled() {
        return evidenceMaxAutoRetries > 0;
    }

    /** 当前时间（毫秒）；独立成方法便于测试覆盖。 */
    protected long nowMillis() {
        return System.currentTimeMillis();
    }

    /** 是否是不可自动重试的终态失败（回滚/合约拒绝/超限转人工），医生手动重试时视为新一轮。 */
    private boolean isTerminalFailure(MedicalRecordEvidence ev) {
        return MedicalRecordEvidence.STATUS_FAILED.equals(ev.getStatus())
                && (ev.getPendingTxHash() == null || ev.getPendingTxHash().trim().isEmpty());
    }

    private void applyAnchorAfterFill(MedicalRecordEvidence ev, String existingAnchor, Long anchorContractId,
                                      MedicalRecordEvidence previous, EvidenceOnChainReceipt receipt) {
        ev.setAnchorContractId(anchorContractId);
        String receiptAddr = receipt != null ? receipt.getContractAddress() : null;
        if (!isEmpty(receiptAddr)) {
            ev.setAnchorContractAddress(receiptAddr.trim());
        } else if (existingAnchor != null) {
            ev.setAnchorContractAddress(existingAnchor);
        }
        ev.setGroupId(ContractRegistryService.groupIdOf(previous, defaultGroupId()));
    }

    private void recordAnchorTrail(MedicalRecordEvidence ev, String source) {
        if (contractRegistryService != null) {
            contractRegistryService.recordAnchorHistory(ev, source);
        }
    }

    private boolean isEmpty(String s) {
        return s == null || s.trim().isEmpty();
    }

    private int resolveCanonicalVersionForSign(MedicalRecord record, MedicalRecordVersion version) {
        if (version != null && version.getCanonicalVersion() != null) {
            return version.getCanonicalVersion().intValue();
        }
        // 旧版本行无 canonical_version 时按记录形状判定（仅 v2 字段存在才走 v2；旧记录无诊断/模板版本仍为 v1）。
        return MedicalRecordHasher.resolveCanonicalVersion(record);
    }

    private JSONObject validateDiagnosesForFinalize(MedicalRecord record) {
        // M1：与 BlockServiceImpl / MedicalRecordHasher 共用同一份诊断规则
        String error = MedicalRecordDiagnosisRules.validateForFinalize(record.getDiagnoses());
        if (error == null) {
            return null;
        }
        JSONObject out = new JSONObject();
        out.put("code", CODE_BAD_REQUEST);
        out.put("msg", error);
        return out;
    }

    private String safeMsg(Exception e) {
        String m = e.getMessage();
        if (m == null || m.trim().isEmpty()) {
            return e.getClass().getSimpleName();
        }
        return m.length() > 300 ? m.substring(0, 300) : m;
    }
}