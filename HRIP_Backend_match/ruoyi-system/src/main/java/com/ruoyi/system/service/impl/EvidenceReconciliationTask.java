package com.ruoyi.system.service.impl;

import com.ruoyi.system.domain.MedicalRecordEvidence;
import com.ruoyi.system.mapper.MedicalRecordEvidenceMapper;
import com.ruoyi.system.service.EvidenceWriteLock;
import com.ruoyi.system.service.MedicalRecordEvidenceService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

/**
 * #126 进程内定时对账任务：扫描 PENDING 存证，先查链再决定确认/失败/有限退避重发。
 *
 * <p>多实例安全：每一轮批次先抢 Redis 批次锁（SET NX + 有限 TTL），只有抢到的实例执行本轮；
 * 每条证据再用与手工存证相同的 per-row 写锁串行化，锁内重读状态，避免与医生手动重试/签署重复写链。
 * 锁服务不可用或拿不到批次锁时直接跳过本轮（失败关闭：宁可下一轮再试，也不并发重发交易）。
 *
 * <p>所有决策逻辑在 {@link MedicalRecordEvidenceService#reconcileEvidence(MedicalRecordEvidence)}；
 * 本类只负责调度、加锁与逐行异常隔离，保证一条坏数据不会拖垮整批。
 */
@Component
public class EvidenceReconciliationTask {

    private static final Logger log = LoggerFactory.getLogger(EvidenceReconciliationTask.class);

    /** 批次互斥锁键：与 per-row 锁分开，多实例部署时同一时刻只有一个执行者。 */
    public static final String BATCH_LOCK_KEY = "meditrust:evidence:reconcile:batch";

    @Autowired(required = false)
    private MedicalRecordEvidenceMapper evidenceMapper;

    @Autowired(required = false)
    private MedicalRecordEvidenceService evidenceService;

    @Autowired(required = false)
    private EvidenceWriteLock evidenceWriteLock;

    /** 扫描开关（默认开启）；测试或运维可显式关闭。 */
    @Value("${meditrust.evidence.reconcile.enabled:true}")
    private boolean enabled = true;

    /** 每轮最多处理多少条 PENDING，避免一次调度占用过久。 */
    @Value("${meditrust.evidence.reconcile.batch-size:50}")
    private int batchSize = 50;

    /** 批次锁 TTL（毫秒），必须覆盖一轮最长处理时间；默认 4 分钟（小于 RedisEvidenceWriteLock 的 5 分钟上限）。 */
    @Value("${meditrust.evidence.reconcile.batch-lock-ttl-millis:240000}")
    private long batchLockTtlMillis = 240_000L;

    /** 默认每 15 秒触发一轮（上一轮完成后计时，不会重叠执行）。 */
    @Scheduled(fixedDelayString = "${meditrust.evidence.reconcile.interval-ms:15000}")
    public void scheduledRun() {
        try {
            runBatch();
        } catch (Exception e) {
            log.warn("存证对账任务调度轮次异常: {}", e.getClass().getSimpleName());
        }
    }

    /**
     * 执行一轮对账。返回本轮由本实例推进的行数；未拿到批次锁（其他实例在执行/Redis 不可用）返回 0。
     */
    public int runBatch() {
        if (!enabled || evidenceMapper == null || evidenceService == null || evidenceWriteLock == null) {
            return 0;
        }
        String batchHolder = UUID.randomUUID().toString();
        long ttl = batchLockTtlMillis > 0L ? batchLockTtlMillis : 240_000L;
        if (!evidenceWriteLock.tryLock(BATCH_LOCK_KEY, batchHolder, ttl)) {
            return 0;
        }
        int progressed = 0;
        try {
            int limit = batchSize > 0 ? batchSize : 50;
            List<MedicalRecordEvidence> pending = evidenceMapper.selectPendingForReconcile(limit);
            if (pending == null) {
                return 0;
            }
            for (MedicalRecordEvidence row : pending) {
                if (row == null || row.getId() == null) {
                    continue;
                }
                try {
                    if (reconcileRow(row)) {
                        progressed++;
                    }
                } catch (Exception e) {
                    log.warn("存证对账单行处理失败，继续下一行: id={} error={}", row.getId(), e.getClass().getSimpleName());
                }
            }
            return progressed;
        } finally {
            try {
                evidenceWriteLock.unlock(BATCH_LOCK_KEY, batchHolder);
            } catch (Exception e) {
                log.warn("存证对账批次锁释放失败，将由 TTL 自动过期: {}", e.getClass().getSimpleName());
            }
        }
    }

    /** 单行：先抢与手工存证同格式的 per-row 锁，锁内调用服务对账，最后只释放自己的锁。 */
    boolean reconcileRow(MedicalRecordEvidence row) {
        Long recordId = row.getRecordId();
        if (recordId == null) {
            return false;
        }
        Integer versionNo = row.getVersionNo() == null ? 1 : row.getVersionNo();
        Integer resolvedGroup = evidenceService.resolveEvidenceGroupId(row.getGroupId());
        Integer group = resolvedGroup != null ? resolvedGroup : (row.getGroupId() != null ? row.getGroupId() : 1);
        String key = perRowLockKey(group, recordId, versionNo, row.getContentHash());
        String holder = UUID.randomUUID().toString();
        long ttl = batchLockTtlMillis > 0L ? batchLockTtlMillis : 240_000L;
        if (!evidenceWriteLock.tryLock(key, holder, ttl)) {
            return false;
        }
        try {
            try {
                evidenceWriteLock.renew(key, holder, ttl);
            } catch (Exception ignored) {
                // 续租失败不阻断本轮对账，由原有 TTL 兜底
            }
            return evidenceService.reconcileEvidence(row);
        } finally {
            try {
                evidenceWriteLock.unlock(key, holder);
            } catch (Exception e) {
                log.warn("存证对账行锁释放失败，将由 TTL 自动过期: {}", e.getClass().getSimpleName());
            }
        }
    }

    /** 与 MedicalRecordEvidenceService#lockKey 完全一致的键格式（两处都不可被外部改写）。 */
    static String perRowLockKey(Integer groupId, Long recordId, Integer versionNo, String contentHash) {
        return "meditrust:evidence:lock:g" + (groupId == null ? 1 : groupId)
                + ":r" + recordId + ":v" + versionNo + ":h" + contentHash;
    }
}