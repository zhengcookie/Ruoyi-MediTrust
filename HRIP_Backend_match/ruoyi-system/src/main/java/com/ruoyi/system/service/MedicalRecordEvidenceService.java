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
import com.ruoyi.system.service.blockchain.ContractRegistryService;
import com.ruoyi.system.service.blockchain.EvidenceOnChainReceipt;
import com.ruoyi.system.service.blockchain.EvidenceReceiptProjection;
import com.ruoyi.system.service.blockchain.EvidenceStoreCommand;
import com.ruoyi.system.service.blockchain.StrictEvidenceVerifier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;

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

    // ------------------------------------------------------------------
    // 签署
    // ------------------------------------------------------------------

    @Transactional(rollbackFor = Exception.class)
    public JSONObject signRecord(Long recordId) {
        JSONObject out = new JSONObject();
        MedicalActor actor = actorResolver.current();
        MedicalRecord record = medicalRecordMapper.selectMedicalRecordById(recordId);
        String resource = "record:" + recordId;
        if (record == null) {
            auditService.recordWrite(actor.getMedicalRole(), actor.getRealName(), "SIGN", resource, false);
            out.put("code", CODE_NOT_FOUND);
            out.put("msg", "病历不存在");
            return out;
        }
        if (!isOwnerDoctor(actor, record)) {
            auditService.accessDenied(actor.getMedicalRole(), actor.getRealName(), "record:sign:" + recordId);
            auditService.recordWrite(actor.getMedicalRole(), actor.getRealName(), "SIGN", resource, false);
            out.put("code", CODE_FORBIDDEN);
            out.put("msg", "只有责任医生可以签署病历");
            return out;
        }
        if (!MedicalRecord.STATUS_COMPLETED.equals(record.getStatus())
                && !MedicalRecord.STATUS_SIGNED.equals(record.getStatus())) {
            auditService.recordWrite(actor.getMedicalRole(), actor.getRealName(), "SIGN", resource, false);
            out.put("code", CODE_BAD_REQUEST);
            out.put("msg", "只有已完成(COMPLETED)的病历可以签署，当前状态：" + record.getStatus());
            return out;
        }

        Integer versionNo = record.getVersionNo() == null ? 1 : record.getVersionNo();
        MedicalRecordEvidence existing = evidenceMapper.selectByRecordAndVersion(recordId, versionNo);
        boolean realEvidenced = existing != null && existing.isRealChainReceipt();
        if (realEvidenced) {
            // 已上链的版本不能重新签名：链上存的是「当时的签名」，改签名只会让本地与链上永久对不上
            auditService.recordWrite(actor.getMedicalRole(), actor.getRealName(), "SIGN", resource, false);
            out.put("code", CODE_BAD_REQUEST);
            out.put("msg", "该版本已上链存证，不能再重新签署");
            return out;
        }

        boolean writesStarted = false;
        try {
            // #122：签署公钥快照必须固化到该版本的 version 行；版本行缺失时无法固化，任何写入前直接拒绝
            MedicalRecordVersion version = versionMapper.selectByRecordAndVersion(recordId, versionNo);
            if (version == null) {
                auditService.recordWrite(actor.getMedicalRole(), actor.getRealName(), "SIGN", resource, false);
                out.put("code", CODE_BAD_REQUEST);
                out.put("msg", "签署失败：版本快照缺失，无法固化签署公钥快照");
                return out;
            }
            MedicalUserProfile doctorProfile = profileMapper.selectByInfoId(record.getDoctorId());
            if (doctorProfile == null) {
                auditService.recordWrite(actor.getMedicalRole(), actor.getRealName(), "SIGN", resource, false);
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
                    auditService.recordWrite(actor.getMedicalRole(), actor.getRealName(), "SIGN", resource, false);
                    return diagnosisError;
                }
            }
            String hash = computeRecordHash(record, canonicalVersion);
            // #123：签名与哈希必须绑定同一份不可变快照。先规范化当前病历字段并固化到版本行，
            // 验真只从此快照重算；不再假定版本行里天然有一份与签名一致的 snapshot。
            String snapshotJson = MedicalRecordCanonicalizer.canonicalJson(
                    MedicalRecordHasher.canonicalFieldsForVersion(record, canonicalVersion));
            // 从第一次写库起任何失败都必须回滚，包括快照已写但签名或公钥固化失败的路径。
            writesStarted = true;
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
            ev.setAnchorContractId(null);
            ev.setAnchorContractAddress(null);
            ev.setOperatorId(actor.getInfoId());
            persistEvidence(ev, existing == null);

            auditService.recordWrite(actor.getMedicalRole(), actor.getRealName(), "SIGN", resource, true);
            out.put("code", CODE_OK);
            out.put("msg", "病历已签署");
            out.put("recordId", recordId);
            out.put("versionNo", versionNo);
            out.put("contentHash", hash);
            out.put("signature", signature);
            out.put("signerPubKey", signerPubKey);
            out.put("status", MedicalRecord.STATUS_SIGNED);
            return out;
        } catch (Exception e) {
            if (writesStarted) {
                try {
                    TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
                } catch (RuntimeException ignored) {
                    // 无事务上下文（纯单测直调）：没有可回滚的事务
                }
            }
            auditService.recordWrite(actor.getMedicalRole(), actor.getRealName(), "SIGN", resource, false);
            out.put("code", CODE_BAD_REQUEST);
            out.put("msg", "签署失败：" + safeMsg(e));
            return out;
        }
    }

    // ------------------------------------------------------------------
    // 存证
    // ------------------------------------------------------------------

    @Transactional(rollbackFor = Exception.class)
    public JSONObject evidenceRecord(Long recordId) {
        JSONObject out = new JSONObject();
        MedicalActor actor = actorResolver.current();
        MedicalRecord record = medicalRecordMapper.selectMedicalRecordById(recordId);
        String resource = "record:" + recordId;
        if (record == null) {
            auditService.recordWrite(actor.getMedicalRole(), actor.getRealName(), "EVIDENCE", resource, false);
            out.put("code", CODE_NOT_FOUND);
            out.put("msg", "病历不存在");
            return out;
        }
        if (!isOwnerDoctor(actor, record)) {
            auditService.accessDenied(actor.getMedicalRole(), actor.getRealName(), "record:evidence:" + recordId);
            auditService.recordWrite(actor.getMedicalRole(), actor.getRealName(), "EVIDENCE", resource, false);
            out.put("code", CODE_FORBIDDEN);
            out.put("msg", "只有责任医生可以发起存证");
            return out;
        }
        if (!MedicalRecord.STATUS_SIGNED.equals(record.getStatus())
                && !MedicalRecord.STATUS_EVIDENCED.equals(record.getStatus())) {
            auditService.recordWrite(actor.getMedicalRole(), actor.getRealName(), "EVIDENCE", resource, false);
            out.put("code", CODE_BAD_REQUEST);
            out.put("msg", "只有已签署(SIGNED)的病历可以上链存证，当前状态：" + record.getStatus());
            return out;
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
            auditService.recordWrite(actor.getMedicalRole(), actor.getRealName(), "EVIDENCE", resource, false);
            out.put("code", CODE_BAD_REQUEST);
            out.put("msg", "该版本已存在内容不同的存证（版本号已占用），拒绝重复上链");
            out.put("failCode", "VERSION_HASH_CONFLICT");
            out.put("retryable", false);
            return out;
        }

        // #124：写前自检只信任本次版本行签署时固化的三要素。旧存证行可能来自上一次尝试，
        // 绝不能拿它的签名/公钥替本次空签名或空快照「补位」后发上链。
        String signature = version != null ? version.getDoctorSignature() : null;
        if (isEmpty(signature)) {
            auditService.recordWrite(actor.getMedicalRole(), actor.getRealName(), "EVIDENCE", resource, false);
            rejectLocal(out, "缺少医生签名，请先签署", "LOCAL_SIGNATURE_MISSING");
            return out;
        }
        // #122：存证只读取该版本签署时固化的公钥快照，绝不回退到医生档案里的最新公钥（换钥后那会冒充旧签名）。
        String signerPubKey = version != null ? version.getSignerPubKey() : null;
        if (isEmpty(signerPubKey)) {
            auditService.recordWrite(actor.getMedicalRole(), actor.getRealName(), "EVIDENCE", resource, false);
            rejectLocal(out, "该版本未固化签署公钥快照，无法存证（历史版本请先回填签名公钥快照）", "LOCAL_PUBLIC_KEY_MISSING");
            return out;
        }

        // 先核对固化快照/哈希/live 病历/签名四者一致，任何一项不过都不接触网关。
        String frozenHash = version.getContentHash();
        if (isEmpty(frozenHash)) {
            auditService.recordWrite(actor.getMedicalRole(), actor.getRealName(), "EVIDENCE", resource, false);
            rejectLocal(out, "该版本未固化内容哈希，无法自检", "LOCAL_HASH_MISSING");
            return out;
        }
        if (isEmpty(version.getSnapshot())) {
            auditService.recordWrite(actor.getMedicalRole(), actor.getRealName(), "EVIDENCE", resource, false);
            rejectLocal(out, "该版本未固化内容快照，无法自检（历史版本请先回填签署快照）", "LOCAL_SNAPSHOT_MISSING");
            return out;
        }
        int canonicalVersion = version.getCanonicalVersion() == null ? 1 : version.getCanonicalVersion().intValue();
        String snapshotHash;
        String liveHash;
        try {
            snapshotHash = MedicalRecordHasher.hashSnapshot(version.getSnapshot(), canonicalVersion);
            liveHash = MedicalRecordHasher.hash(record, canonicalVersion);
        } catch (Exception e) {
            auditService.recordWrite(actor.getMedicalRole(), actor.getRealName(), "EVIDENCE", resource, false);
            rejectLocal(out, "该版本内容快照无法自检：" + safeMsg(e), "LOCAL_HASH_MISMATCH");
            return out;
        }
        if (!frozenHash.equals(snapshotHash) || !frozenHash.equals(liveHash)) {
            auditService.recordWrite(actor.getMedicalRole(), actor.getRealName(), "EVIDENCE", resource, false);
            rejectLocal(out, "本地内容自检失败：病历正文或固化快照与签署哈希不一致，请重新签署", "LOCAL_HASH_MISMATCH");
            return out;
        }
        if (!signatureService.verify(frozenHash, signature, signerPubKey)) {
            auditService.recordWrite(actor.getMedicalRole(), actor.getRealName(), "EVIDENCE", resource, false);
            rejectLocal(out, "本地签名自检失败：签名与固化公钥/内容哈希不匹配，请重新签署", "LOCAL_SIGNATURE_INVALID");
            return out;
        }
        hash = frozenHash;

        // 本地已有同一版本的真实链上存证：直接幂等返回，不再问链
        if (existing != null && MedicalRecordEvidence.STATUS_EVIDENCED.equals(existing.getStatus())
                && hash.equals(existing.getContentHash())
                && existing.isRealChainReceipt()) {
            auditService.recordWrite(actor.getMedicalRole(), actor.getRealName(), "EVIDENCE", resource, true);
            out.put("code", CODE_OK);
            out.put("msg", "已存在上链存证（幂等返回）");
            fillEvidenceOut(out, existing, record.getStatus());
            out.put("idempotent", true);
            return out;
        }

        // 本地没有但链上有（例如本地库被回滚/重建）：以链为准，补写本地记录，不重复上链
        String existingAnchor = ContractRegistryService.anchorAddressOf(existing);
        // 只对「恢复查询」做降级；一致性判断、冲突落库和补登本身抛出的异常不能被吞掉后继续发交易。
        EvidenceOnChainReceipt onChain = null;
        try {
            // 恢复路径：只有这里需要找回原始交易回执，所以用 queryEvidenceWithTx（验真走 queryEvidence，不扫区块）
            // 已有锚定地址的证据只向自身锚定合约找回；无锚定的历史行回退默认地址。
            onChain = existingAnchor != null
                    ? gateway.queryEvidenceWithTxAt(ContractRegistryService.groupIdOf(existing, defaultGroupId()),
                            existingAnchor, recordId, versionNo, hash)
                    : gateway.queryEvidenceWithTx(recordId, versionNo, hash);
        } catch (Exception ignored) {
            // 查询失败不影响提交：真正的判据是 storeEvidence 的回执 + 写后目标合约回读
        }
        if (onChain != null && MedicalRecordEvidence.STATUS_EVIDENCED.equals(onChain.getStatus())
                && (isEmpty(onChain.getTxHash()) || isEmpty(onChain.getBlockNumber()))) {
            // 链上确有这笔存证，但没能在回扫窗口内定位原始交易：不能退而写一条没有 txHash 的 EVIDENCED，
            // 也不能用 storeEvidence 的幂等交易回执冒充原始存证回执；明确失败，留给运维调大回扫窗口后重试。
            auditService.recordWrite(actor.getMedicalRole(), actor.getRealName(), "EVIDENCE", resource, false);
            out.put("code", CODE_BAD_REQUEST);
            out.put("msg", "链上已存在该版本存证，但未能在回扫窗口内找回原始交易回执，未写入本地回执（可调大 fisco.tx-recovery.max-blocks 后重试）");
            out.put("failCode", "MISSING_RECEIPT_ONLY");
            out.put("retryable", false);
            return out;
        }
        if (onChain != null && MedicalRecordEvidence.STATUS_EVIDENCED.equals(onChain.getStatus())) {
            // #122：补登只接受「与本地版本快照自洽」的链上回执：
            // 链上签名非空且等于版本签名、用该版本固化的公钥验签通过、链上公钥等于固化公钥、链上哈希等于本地哈希。
            // 任何一项不一致都是冲突（本地版本与链上不是同一份签署），绝不能拿链上值覆盖本地快照。
            String versionSignature = version.getDoctorSignature();
            String chainSignature = onChain.getDoctorSignature();
            boolean chainConsistent = chainRecordMatchesLocal(onChain, hash, versionSignature, signerPubKey);
            if (!chainConsistent) {
                auditService.recordWrite(actor.getMedicalRole(), actor.getRealName(), "EVIDENCE", resource, false);
                String message = "链上存证与本地版本快照冲突（哈希、签名或公钥不一致），拒绝补登本地回执";
                if (existing != null) {
                    existing.setStatus(MedicalRecordEvidence.STATUS_FAILED);
                    existing.setFailCode("CHAIN_STATE_CONFLICT");
                    existing.setFailReason(message);
                    existing.clearReceipt();
                    existing.setOperatorId(actor.getInfoId());
                    persistEvidence(existing, false);
                }
                out.put("code", CODE_BAD_REQUEST);
                out.put("msg", message);
                out.put("failCode", "CHAIN_STATE_CONFLICT");
                out.put("retryable", false);
                return out;
            }
            MedicalRecordEvidence ev = existing != null ? existing : new MedicalRecordEvidence();
            // 冲突校验已通过：链上签名、公钥与版本快照逐字一致，回执按版本快照的签名与公钥补登。
            fillFromReceipt(ev, recordId, versionNo, hash, versionSignature, signerPubKey, onChain, actor.getInfoId());
            applyAnchorAfterFill(ev, existingAnchor, existing != null ? existing.getAnchorContractId() : null, existing, onChain);
            persistEvidence(ev, existing == null);
            recordAnchorTrail(ev, "RECOVERY");
            versionMapper.updateContentHashAndSignature(recordId, versionNo, hash, chainSignature);
            medicalRecordMapper.updateStatus(recordId, MedicalRecord.STATUS_EVIDENCED, versionNo, hash,
                    String.valueOf(actor.getInfoId()));
            auditService.recordWrite(actor.getMedicalRole(), actor.getRealName(), "EVIDENCE", resource, true);
            out.put("code", CODE_OK);
            out.put("msg", "链上已存在该版本存证（幂等返回）");
            fillEvidenceOut(out, ev, MedicalRecord.STATUS_EVIDENCED);
            out.put("idempotent", true);
            return out;
        }

        try {
            EvidenceStoreCommand cmd = new EvidenceStoreCommand();
            cmd.setRecordId(recordId);
            cmd.setVersionNo(versionNo);
            cmd.setContentHash(hash);
            cmd.setDoctorSignature(signature);
            cmd.setSignerPubKey(signerPubKey);
            cmd.setOperatorId(actor.getInfoId());

            MedicalRecordEvidence ev = existing != null ? existing : new MedicalRecordEvidence();
            ContractRegistryService.WriteTarget target = contractRegistryService != null
                    ? contractRegistryService.resolveWriteTarget() : null;
            EvidenceOnChainReceipt receipt;
            if (target != null && target.isRegistryBacked()) {
                // 新存证只向当前 ACTIVE_WRITE 合约发 storeEvidence，并锁定其地址与群组到本证据行
                receipt = gateway.storeEvidenceAt(target.getGroupId(), target.getAddress(), cmd);
            } else {
                receipt = gateway.storeEvidence(cmd);
            }

            // #124：交易回执只是写了什么的自述。先严格验回执状态，再按本次真实目标合约回读链上三要素；
            // 回读不一致时绝不能用链上被篡改的值覆盖本地原签名/原公钥，也不能置 EVIDENCED。
            requireSuccessfulReceipt(receipt);
            boolean registryBacked = target != null && target.isRegistryBacked();
            String targetAddress = registryBacked ? target.getAddress()
                    : (!isEmpty(receipt.getContractAddress()) ? receipt.getContractAddress().trim()
                    : ContractRegistryService.anchorAddressOf(existing));
            if (isEmpty(targetAddress)) {
                throw new EvidenceWriteFailure("MISSING_TARGET_ADDRESS", "链上未返回写入的目标合约地址，无法回读核对", false);
            }
            if (registryBacked && !isEmpty(receipt.getContractAddress())
                    && !targetAddress.equalsIgnoreCase(receipt.getContractAddress().trim())) {
                throw new EvidenceWriteFailure("CHAIN_STATE_CONFLICT", "存证冲突：返回的合约地址不是本次写入的目标合约", false);
            }
            Integer targetGroup = registryBacked ? target.getGroupId() : defaultGroupId();
            EvidenceOnChainReceipt readback = gateway.queryEvidenceAt(targetGroup, targetAddress,
                    recordId, versionNo, frozenHash);
            boolean readbackConsistent = readback != null
                    && MedicalRecordEvidence.STATUS_EVIDENCED.equals(readback.getStatus())
                    && chainRecordMatchesLocal(readback, frozenHash, signature, signerPubKey);
            if (!readbackConsistent) {
                throw new EvidenceWriteFailure("CHAIN_STATE_CONFLICT",
                        "链上回读与本地版本快照冲突（哈希、签名或公钥不一致），存证未生效", false);
            }

            fillFromReceipt(ev, recordId, versionNo, hash, signature, signerPubKey, receipt, actor.getInfoId());
            ev.setContractAddress(targetAddress);
            ev.setFailCode(null);
            if (registryBacked) {
                ev.setAnchorContractId(target.getId());
                ev.setAnchorContractAddress(targetAddress);
                ev.setGroupId(target.getGroupId());
            } else {
                ev.setAnchorContractId(null);
                ev.setAnchorContractAddress(targetAddress);
                ev.setGroupId(defaultGroupId());
            }
            persistEvidence(ev, existing == null);
            recordAnchorTrail(ev, "EVIDENCE");
            medicalRecordMapper.updateStatus(recordId, MedicalRecord.STATUS_EVIDENCED, versionNo, hash,
                    String.valueOf(actor.getInfoId()));

            auditService.recordWrite(actor.getMedicalRole(), actor.getRealName(), "EVIDENCE", resource, true);
            out.put("code", CODE_OK);
            out.put("msg", "病历已上链存证");
            fillEvidenceOut(out, ev, MedicalRecord.STATUS_EVIDENCED);
            out.put("idempotent", false);
            return out;
        } catch (Exception e) {
            EvidenceWriteFailure failure = e instanceof EvidenceWriteFailure
                    ? (EvidenceWriteFailure) e : classifyEvidenceWriteFailure(e);
            MedicalRecordEvidence ev = existing != null ? existing : new MedicalRecordEvidence();
            ev.setRecordId(recordId);
            ev.setVersionNo(versionNo);
            ev.setContentHash(hash);
            ev.setDoctorSignature(signature);
            ev.setSignerPubKey(signerPubKey);
            ev.setStatus(MedicalRecordEvidence.STATUS_FAILED);
            ev.setFailCode(failure.failCode);
            ev.setFailReason(failure.detail == null ? safeMsg(e) : failure.getMessage());
            // 失败不能保留上一次的回执：否则页面会继续展示旧 tx 或 seed marker 作为当前存证
            ev.clearReceipt();
            ev.setOperatorId(actor.getInfoId());
            persistEvidence(ev, existing == null);
            auditService.recordWrite(actor.getMedicalRole(), actor.getRealName(), "EVIDENCE", resource, false);
            out.put("code", CODE_BAD_REQUEST);
            out.put("msg", (failure.retryable ? "存证失败，可重试：" : "存证失败：") + failure.getMessage());
            out.put("status", MedicalRecordEvidence.STATUS_FAILED);
            out.put("failCode", failure.failCode);
            out.put("retryable", failure.retryable);
            return out;
        }
    }

    // ------------------------------------------------------------------
    // 验真
    // ------------------------------------------------------------------

    public JSONObject verifyRecord(Long recordId) {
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

        Integer versionNo = record.getVersionNo() == null ? 1 : record.getVersionNo();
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
        if (ContractRegistryService.anchorAddressOf(ev) != null) {
            out.put("anchorContractAddress", ContractRegistryService.anchorAddressOf(ev));
            out.put("groupId", ev.getGroupId() != null ? ev.getGroupId() : defaultGroupId());
        }
    }

    private Integer defaultGroupId() {
        return evidenceDefaultGroupId == null ? 1 : evidenceDefaultGroupId;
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