package com.ruoyi.system.service.blockchain;

import com.alibaba.fastjson2.JSONObject;
import com.ruoyi.system.domain.MedicalActor;
import com.ruoyi.system.domain.MedicalContractRegistry;
import com.ruoyi.system.domain.MedicalRecordAnchorHistory;
import com.ruoyi.system.domain.MedicalRecordEvidence;
import com.ruoyi.system.mapper.MedicalContractRegistryMapper;
import com.ruoyi.system.mapper.MedicalRecordAnchorHistoryMapper;
import com.ruoyi.system.service.MedicalActorResolver;
import com.ruoyi.system.service.MedicalAuditService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;

/**
 * 合约台账与锚定路由解析器（T02 / ADR-0005 深模块）。
 *
 * <p>职责：
 * <ul>
 *   <li>新存证解析当前群组的 ACTIVE_WRITE 目标（无台账/无有效 ACTIVE_WRITE 时回退配置的 fisco 合约地址）；</li>
 *   <li>查询与验真解析证据行自身的锚定合约地址与群组；</li>
 *   <li>同群组切换 ACTIVE_WRITE 保证最多一条（先降级旧 ACTIVE_WRITE 再提升目标，配合 DB 生成列唯一索引兜底）；</li>
 *   <li>管理员台账查询（非管理员拒绝）。</li>
 * </ul>
 */
@Service
public class ContractRegistryService {

    private static final Logger log = LoggerFactory.getLogger(ContractRegistryService.class);

    private static final int CODE_OK = 200;
    private static final int CODE_BAD_REQUEST = 400;
    private static final int CODE_FORBIDDEN = 403;

    private final MedicalContractRegistryMapper registryMapper;
    private final MedicalRecordAnchorHistoryMapper historyMapper;
    private final MedicalActorResolver actorResolver;
    private final MedicalAuditService auditService;

    @Value("${fisco.groupId:1}")
    private Integer defaultGroupId = 1;

    @Value("${fisco.contractAddress.evidence:}")
    private String fallbackContractAddress = "";

    @Autowired
    public ContractRegistryService(MedicalContractRegistryMapper registryMapper,
                                   MedicalRecordAnchorHistoryMapper historyMapper,
                                   MedicalActorResolver actorResolver,
                                   MedicalAuditService auditService) {
        this.registryMapper = registryMapper;
        this.historyMapper = historyMapper;
        this.actorResolver = actorResolver;
        this.auditService = auditService;
    }

    /** 新存证只读当前群组的 ACTIVE_WRITE；未迁移/未配置有效地址时回退配置的 fisco 地址。 */
    public WriteTarget resolveWriteTarget() {
        int gid = defaultGroupId();
        MedicalContractRegistry active = registryMapper.selectActiveWriteByGroup(gid);
        if (active != null && notBlank(active.getContractAddress())) {
            return new WriteTarget(active.getId(), active.getContractAddress().trim(), gid, true);
        }
        String fallback = fallbackContractAddress == null ? "" : fallbackContractAddress.trim();
        return new WriteTarget(null, fallback, gid, false);
    }

    public Integer defaultGroupId() {
        return defaultGroupId == null ? 1 : defaultGroupId;
    }

    /** 证据行的锚定合约地址：显式锚定列优先，其次历史 contract_address（排除 seed 占位）。 */
    public static String anchorAddressOf(MedicalRecordEvidence ev) {
        if (ev == null) {
            return null;
        }
        String explicit = ev.getAnchorContractAddress();
        if (notBlank(explicit) && !MedicalRecordEvidence.SEED_CONTRACT_ADDRESS.equals(explicit.trim())) {
            return explicit.trim();
        }
        String legacy = ev.getContractAddress();
        if (notBlank(legacy) && !MedicalRecordEvidence.SEED_CONTRACT_ADDRESS.equals(legacy.trim())) {
            return legacy.trim();
        }
        return null;
    }

    public static Integer groupIdOf(MedicalRecordEvidence ev, Integer defaultGroupId) {
        if (ev != null && ev.getGroupId() != null) {
            return ev.getGroupId();
        }
        return defaultGroupId == null ? 1 : defaultGroupId;
    }

    /** 追加一条锚定留痕（失败只记日志，不阻塞主存证流程）。 */
    public void recordAnchorHistory(MedicalRecordEvidence ev, String source) {
        if (ev == null || historyMapper == null || anchorAddressOf(ev) == null) {
            return;
        }
        try {
            MedicalRecordAnchorHistory h = new MedicalRecordAnchorHistory();
            h.setRecordId(ev.getRecordId());
            h.setVersionNo(ev.getVersionNo());
            h.setEvidenceId(ev.getId());
            h.setAnchorContractId(ev.getAnchorContractId());
            h.setContractAddress(anchorAddressOf(ev));
            h.setGroupId(groupIdOf(ev, defaultGroupId()));
            h.setTxHash(ev.getTxHash());
            h.setBlockNumber(ev.getBlockNumber());
            h.setAnchorStatus(MedicalRecordAnchorHistory.STATUS_ANCHORED);
            h.setOperatorId(ev.getOperatorId());
            h.setSource(source);
            historyMapper.insertHistory(h);
        } catch (Exception e) {
            log.warn("写入锚定留痕失败（不阻塞存证）: recordId={}, err={}", ev.getRecordId(), e.getMessage());
        }
    }

    /** 同群组切换 ACTIVE_WRITE：事务内先降级旧 ACTIVE_WRITE，再把目标置为 ACTIVE_WRITE。 */
    @Transactional(rollbackFor = Exception.class)
    public JSONObject switchActiveWrite(Long contractId) {
        JSONObject denied = requireAdmin("contract:registry:switch");
        if (denied != null) {
            return denied;
        }
        JSONObject out = new JSONObject();
        MedicalContractRegistry target = contractId == null ? null : registryMapper.selectById(contractId);
        if (target == null) {
            out.put("code", CODE_BAD_REQUEST);
            out.put("msg", "合约台账记录不存在：" + contractId);
            return out;
        }
        if (!notBlank(target.getContractAddress())) {
            out.put("code", CODE_BAD_REQUEST);
            out.put("msg", "目标合约未配置有效合约地址：" + contractId);
            return out;
        }
        int groupId = target.getGroupId() == null ? defaultGroupId() : target.getGroupId();
        return promoteActiveWrite(target, groupId, "CONTRACT_SWITCH_ACTIVE_WRITE");
    }

    /**
     * #130 一键回滚到 V1：与切换同一事务语义（先降级同群组其余 ACTIVE_WRITE，再提升 V1），
     * 已写入 V2 的历史证据仍按各自锚定地址去 V2 验真，规则不放松。
     */
    @Transactional(rollbackFor = Exception.class)
    public JSONObject rollbackToV1() {
        JSONObject denied = requireAdmin("contract:registry:rollback-v1");
        if (denied != null) {
            return denied;
        }
        int groupId = defaultGroupId();
        List<MedicalContractRegistry> all = registryMapper.selectAll(groupId);
        MedicalContractRegistry v1 = null;
        if (all != null) {
            for (MedicalContractRegistry c : all) {
                if (c != null && "V1".equalsIgnoreCase(c.getContractVersion() == null ? "" : c.getContractVersion().trim())
                        && notBlank(c.getContractAddress())) {
                    v1 = c;
                    break;
                }
            }
        }
        JSONObject out = new JSONObject();
        if (v1 == null) {
            out.put("code", CODE_BAD_REQUEST);
            out.put("msg", "当前群组未找到可用的 V1 合约台账记录，无法回滚");
            return out;
        }
        int targetGroup = v1.getGroupId() == null ? groupId : v1.getGroupId();
        JSONObject outOk = promoteActiveWrite(v1, targetGroup, "CONTRACT_ROLLBACK_V1");
        outOk.put("contractVersion", "V1");
        return outOk;
    }

    /** 事务内提升目标为同群组唯一 ACTIVE_WRITE 并记管理员审计。 */
    private JSONObject promoteActiveWrite(MedicalContractRegistry target, int groupId, String auditAction) {
        registryMapper.demoteActiveWrite(groupId, target.getId());
        registryMapper.updateRole(target.getId(), MedicalContractRegistry.ROLE_ACTIVE_WRITE);
        if (auditService != null) {
            MedicalActor actor = actorResolver.current();
            auditService.adminWrite(actor.getMedicalRole(), actor.getRealName(), auditAction,
                    "group:" + groupId + ",contract:" + target.getId());
        }
        JSONObject out = new JSONObject();
        out.put("code", CODE_OK);
        out.put("contractId", target.getId());
        out.put("groupId", groupId);
        return out;
    }

    public JSONObject listContractsForAdmin() {
        JSONObject denied = requireAdmin("contract:registry:list");
        if (denied != null) {
            return denied;
        }
        List<JSONObject> items = new ArrayList<>();
        for (MedicalContractRegistry c : registryMapper.selectAll(null)) {
            items.add(toJson(c));
        }
        JSONObject out = new JSONObject();
        out.put("code", CODE_OK);
        out.put("contracts", items);
        return out;
    }

    public JSONObject currentWriteContractForAdmin() {
        JSONObject denied = requireAdmin("contract:registry:current-write");
        if (denied != null) {
            return denied;
        }
        MedicalContractRegistry active = registryMapper.selectActiveWriteByGroup(defaultGroupId());
        JSONObject out = new JSONObject();
        out.put("code", CODE_OK);
        out.put("groupId", defaultGroupId());
        out.put("activeWrite", active == null ? null : toJson(active));
        return out;
    }

    private JSONObject requireAdmin(String action) {
        MedicalActor actor = actorResolver == null ? null : actorResolver.current();
        boolean isAdmin = actor != null && (actor.isAdmin() || actor.hasSysRole("admin"));
        if (!isAdmin) {
            if (auditService != null && actor != null) {
                auditService.accessDenied(actor.getMedicalRole(), actor.getRealName(), action);
            }
            JSONObject denied = new JSONObject();
            denied.put("code", CODE_FORBIDDEN);
            denied.put("msg", "仅管理员可查看合约台账与当前写入合约");
            return denied;
        }
        return null;
    }

    private static JSONObject toJson(MedicalContractRegistry c) {
        JSONObject obj = new JSONObject();
        obj.put("id", c.getId());
        obj.put("contractName", c.getContractName());
        obj.put("contractVersion", c.getContractVersion());
        obj.put("contractAddress", c.getContractAddress());
        obj.put("groupId", c.getGroupId());
        obj.put("codeHash", c.getCodeHash());
        obj.put("deployTxHash", c.getDeployTxHash());
        obj.put("role", c.getRole());
        obj.put("remark", c.getRemark());
        obj.put("createdAt", c.getCreatedAt());
        obj.put("updatedAt", c.getUpdatedAt());
        return obj;
    }

    private static boolean notBlank(String s) {
        return s != null && !s.trim().isEmpty();
    }

    /** 新存证写入目标解析结果。registryBacked=false 表示台账未给出可用 ACTIVE_WRITE，回退配置地址。 */
    public static final class WriteTarget {
        private final Long id;
        private final String address;
        private final Integer groupId;
        private final boolean registryBacked;

        public WriteTarget(Long id, String address, Integer groupId, boolean registryBacked) {
            this.id = id;
            this.address = address;
            this.groupId = groupId;
            this.registryBacked = registryBacked;
        }

        public Long getId() { return id; }
        public String getAddress() { return address; }
        public Integer getGroupId() { return groupId; }
        public boolean isRegistryBacked() { return registryBacked; }
    }
}
