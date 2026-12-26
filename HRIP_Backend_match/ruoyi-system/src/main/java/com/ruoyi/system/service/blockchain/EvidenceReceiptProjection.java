package com.ruoyi.system.service.blockchain;

import com.alibaba.fastjson2.JSONObject;
import com.ruoyi.system.domain.MedicalRecordEvidence;
import org.springframework.stereotype.Service;

/**
 * 存证回执字段的唯一对外投影口：病历列表、管理员元数据与验真响应共用。
 *
 * <p>seed 数据里的本地占位 marker 不是链上回执（见 {@link MedicalRecordEvidence#isRealChainReceipt()}）。
 * 只有真实回执才允许带出 txHash / blockNumber / contractAddress / evidenceTime 与 EVIDENCED；
 * 否则验真响应只能报 PENDING（真实失败可报 FAILED + failReason），不得把占位值当证据。
 *
 * <p>#126：无论 PENDING / FAILED / EVIDENCED，都稳定带出 failCode 与 retryable：
 * PENDING（结果未知或等待自动重试）为 true；回滚/合约拒绝/冲突/超过重试上限为 false；
 * 已确认成功的行为 false 且 failCode 为空。pendingTxHash 只给 PENDING 排查用，绝不冒充 txHash。
 */
@Service
public class EvidenceReceiptProjection {

    /**
     * 列表 / 管理员元数据视图：真实回执带完整摘要；真实失败保留 FAILED + failReason
     * （医生端据此显示「存证失败 / 重试存证」，患者端据此显示失败状态）；
     * 其余（seed 占位行等）一律 PENDING 且不带任何回执字段。
     */
    public void applyListProjection(JSONObject out, MedicalRecordEvidence ev) {
        if (ev == null) {
            return;
        }
        if (ev.isRealChainReceipt()) {
            out.put("evidenceStatus", ev.getStatus());
            out.put("txHash", ev.getTxHash());
            out.put("blockNumber", ev.getBlockNumber());
            out.put("evidenceTime", ev.getEvidenceTime());
            putRetryFacts(out, ev, false);
        } else if (MedicalRecordEvidence.STATUS_FAILED.equals(ev.getStatus())) {
            out.put("evidenceStatus", MedicalRecordEvidence.STATUS_FAILED);
            out.put("failReason", ev.getFailReason());
            putRetryFacts(out, ev, false);
        } else {
            out.put("evidenceStatus", MedicalRecordEvidence.STATUS_PENDING);
            putRetryFacts(out, ev, true);
        }
    }

    /** 验真响应：真实回执原样投影；占位行不暴露任何伪回执字段，也不冒充 EVIDENCED。 */
    public void applyVerifyProjection(JSONObject out, MedicalRecordEvidence ev) {
        if (ev == null) {
            return;
        }
        if (ev.isRealChainReceipt()) {
            out.put("txHash", ev.getTxHash());
            out.put("blockNumber", ev.getBlockNumber());
            out.put("contractAddress", ev.getContractAddress());
            out.put("evidenceTime", ev.getEvidenceTime());
            out.put("evidenceStatus", ev.getStatus());
            out.put("failReason", ev.getFailReason());
            putRetryFacts(out, ev, false);
        } else if (MedicalRecordEvidence.STATUS_FAILED.equals(ev.getStatus())) {
            out.put("evidenceStatus", MedicalRecordEvidence.STATUS_FAILED);
            out.put("failReason", ev.getFailReason());
            putRetryFacts(out, ev, false);
        } else {
            out.put("evidenceStatus", MedicalRecordEvidence.STATUS_PENDING);
            putRetryFacts(out, ev, true);
        }
    }

    /** 稳定失败码与可重试语义；PENDING 永不带任何链上回执字段。 */
    private void putRetryFacts(JSONObject out, MedicalRecordEvidence ev, boolean pending) {
        if (!pending) {
            out.remove("pendingTxHash");
        } else if (ev.getPendingTxHash() != null && !ev.getPendingTxHash().trim().isEmpty()) {
            out.put("pendingTxHash", ev.getPendingTxHash());
        }
        if (ev.getFailCode() != null && !ev.getFailCode().trim().isEmpty()) {
            out.put("failCode", ev.getFailCode());
        }
        boolean retryable = ev.getRetryable() != null ? ev.getRetryable().booleanValue() : pending;
        out.put("retryable", retryable);
    }
}
