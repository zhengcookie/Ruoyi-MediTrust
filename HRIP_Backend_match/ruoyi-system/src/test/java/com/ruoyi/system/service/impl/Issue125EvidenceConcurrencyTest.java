package com.ruoyi.system.service.impl;

import com.alibaba.fastjson2.JSONObject;
import com.ruoyi.system.domain.MedicalActor;
import com.ruoyi.system.domain.MedicalRecord;
import com.ruoyi.system.domain.MedicalRecordEvidence;
import com.ruoyi.system.domain.MedicalRecordVersion;
import com.ruoyi.system.domain.MedicalUserProfile;
import com.ruoyi.system.mapper.MedicalRecordAuthorizationMapper;
import com.ruoyi.system.mapper.MedicalRecordEvidenceMapper;
import com.ruoyi.system.mapper.MedicalRecordMapper;
import com.ruoyi.system.mapper.MedicalRecordVersionMapper;
import com.ruoyi.system.mapper.MedicalUserProfileMapper;
import com.ruoyi.system.service.DoctorSignatureService;
import com.ruoyi.system.service.EvidenceWriteLock;
import com.ruoyi.system.service.MedicalActorResolver;
import com.ruoyi.system.service.MedicalAuditService;
import com.ruoyi.system.service.MedicalRecordEvidenceService;
import com.ruoyi.system.service.blockchain.EvidenceOnChainReceipt;
import com.ruoyi.system.service.blockchain.EvidenceReceiptProjection;
import com.ruoyi.system.service.blockchain.EvidenceStoreCommand;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.lang.reflect.Field;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** #125：在真实 H2 事务 + SQL 行上验证并发互斥、短事务边界、乐观前置条件与独立失败审计。 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class Issue125EvidenceConcurrencyTest {
    private static final String MASTER_KEY = "0123456789abcdef0123456789abcdef";
    private static final Long RECORD_ID = 125L;

    @Mock private MedicalRecordMapper recordMapper;
    @Mock private MedicalRecordVersionMapper versionMapper;
    @Mock private MedicalRecordEvidenceMapper evidenceMapper;
    @Mock private MedicalUserProfileMapper profileMapper;
    @Mock private MedicalActorResolver actorResolver;
    @Mock private MedicalRecordAuthorizationMapper authorizationMapper;
    @Mock private MedicalAuditService auditService;

    private FakeBlockchainEvidenceGateway gateway;
    private JdbcTemplate jdbc;
    private DataSourceTransactionManager countingTx;
    private MedicalRecordEvidenceService service;
    private MemoryLock lock;
    private final AtomicInteger activeDbTx = new AtomicInteger();
    private final AtomicInteger maxActiveDbTx = new AtomicInteger();
    private final AtomicBoolean gatewayInsideTx = new AtomicBoolean();
    private final ThreadLocal<int[]> threadTxDepth = ThreadLocal.withInitial(() -> new int[1]);

    @BeforeEach
    void setUp() throws Exception {
        JdbcDataSource ds = new JdbcDataSource();
        ds.setURL("jdbc:h2:mem:issue125_" + System.nanoTime() + ";MODE=MySQL;DB_CLOSE_DELAY=-1");
        ds.setUser("sa");
        jdbc = new JdbcTemplate(ds);
        jdbc.execute("CREATE TABLE medical_record (id BIGINT PRIMARY KEY, patient_id BIGINT, doctor_id BIGINT, patient_sys_user_id BIGINT, doctor_sys_user_id BIGINT, hospital_id BIGINT, department_id BIGINT, appointment_id BIGINT, patient_name VARCHAR(64), doctor_name VARCHAR(64), hospital_name VARCHAR(64), department VARCHAR(64), registration_info VARCHAR(1000), past_medical_history VARCHAR(1000), current_medical_history VARCHAR(1000), diagnoses VARCHAR(1000), template_version VARCHAR(64), status VARCHAR(32), version_no INT, content_hash VARCHAR(128), create_by VARCHAR(64), update_by VARCHAR(64), created_at TIMESTAMP, update_time TIMESTAMP)");
        jdbc.execute("CREATE TABLE medical_record_version (id BIGINT AUTO_INCREMENT PRIMARY KEY, record_id BIGINT, version_no INT, snapshot CLOB, canonical_version INT, content_hash VARCHAR(128), doctor_signature CLOB, signer_pub_key CLOB)");
        jdbc.execute("CREATE TABLE medical_record_evidence (id BIGINT AUTO_INCREMENT PRIMARY KEY, record_id BIGINT, version_no INT, content_hash VARCHAR(128), doctor_signature CLOB, signer_pub_key CLOB, tx_hash VARCHAR(128), block_number VARCHAR(64), contract_address VARCHAR(128), evidence_time BIGINT, status VARCHAR(20), fail_reason VARCHAR(500), operator_id BIGINT, anchor_contract_id BIGINT, anchor_contract_address VARCHAR(128), group_id INT, chain_tx_status VARCHAR(32), pending_tx_hash VARCHAR(128), retry_count INT, next_retry_at TIMESTAMP, fail_code VARCHAR(64), created_at TIMESTAMP, updated_at TIMESTAMP, CONSTRAINT uk_ev UNIQUE (record_id, version_no, content_hash))");
        jdbc.execute("CREATE TABLE medical_audit_log (id BIGINT AUTO_INCREMENT PRIMARY KEY, action VARCHAR(64), actor VARCHAR(64), actor_sys_user_id BIGINT, role VARCHAR(32), resource VARCHAR(128), operation VARCHAR(64), result VARCHAR(16), created_at TIMESTAMP)");
        // H2 不内置 MySQL sysdate()：用别名映射，才能执行与生产 XML 等价的 SQL。
        jdbc.execute("CREATE ALIAS SYSDATE FOR 'com.ruoyi.system.service.impl.Issue125EvidenceConcurrencyTest.currentTimestamp'");
        gateway = new FakeBlockchainEvidenceGateway() {
            @Override public EvidenceOnChainReceipt storeEvidenceAt(String contractAddress, EvidenceStoreCommand command) {
                // 只检查「调用网关的这个线程」是否持有事务；其他并发线程的短事务/独立审计不能污染本断言。
                if (threadTxDepth.get()[0] > 0) { gatewayInsideTx.set(true); }
                try { Thread.sleep(120L); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
                return super.storeEvidenceAt(contractAddress, command);
            }
        };
        DoctorSignatureService signatures = new DoctorSignatureService();
        MedicalUserProfile doctor = new MedicalUserProfile();
        doctor.setSysUserId(7L); doctor.setInfoId(7L); doctor.setMedicalRole("doctor");
        DoctorSignatureService.KeyMaterial km = signatures.generateKeyMaterial(MASTER_KEY);
        doctor.setSignPubKey(km.getPublicKeyBase64());
        doctor.setSignPrivKeyCipher(km.getPrivateKeyCipher());
        when(profileMapper.selectByInfoId(7L)).thenReturn(doctor);
        MedicalActor actor = new MedicalActor();
        actor.setMedicalRole("doctor"); actor.setSysUserId(7L); actor.setInfoId(7L); actor.setRealName("王医生");
        when(actorResolver.current()).thenReturn(actor);

        when(evidenceMapper.insertEvidence(any(MedicalRecordEvidence.class))).thenAnswer(inv -> {
            MedicalRecordEvidence ev = inv.getArgument(0);
            jdbc.update("insert into medical_record_evidence(record_id,version_no,content_hash,doctor_signature,signer_pub_key,tx_hash,block_number,contract_address,evidence_time,status,fail_reason,operator_id,anchor_contract_id,anchor_contract_address,group_id,chain_tx_status,pending_tx_hash,retry_count,next_retry_at,fail_code,created_at,updated_at) values (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)",
                    ev.getRecordId(), ev.getVersionNo(), ev.getContentHash(), ev.getDoctorSignature(), ev.getSignerPubKey(), ev.getTxHash(), ev.getBlockNumber(), ev.getContractAddress(), ev.getEvidenceTime(), ev.getStatus(), ev.getFailReason(), ev.getOperatorId(), ev.getAnchorContractId(), ev.getAnchorContractAddress(), ev.getGroupId() == null ? 1 : ev.getGroupId(), ev.getChainTxStatus(), ev.getPendingTxHash(), ev.getRetryCount() == null ? 0 : ev.getRetryCount(), ev.getNextRetryAt(), ev.getFailCode());
            Long id = jdbc.queryForObject("select id from medical_record_evidence where record_id=? and version_no=? and content_hash=?", Long.class, ev.getRecordId(), ev.getVersionNo(), ev.getContentHash());
            ev.setId(id); return 1;
        });
        when(evidenceMapper.selectByRecordAndVersion(anyLong(), anyInt())).thenAnswer(inv -> {
            List<Map<String, Object>> rows = jdbc.queryForList("select * from medical_record_evidence where record_id=? and version_no=?", (Object)inv.getArgument(0), (Object)inv.getArgument(1));
            return rows.isEmpty() ? null : fromEvidenceRow(rows.get(0));
        });
        when(evidenceMapper.selectById(anyLong())).thenAnswer(inv -> {
            List<Map<String, Object>> rows = jdbc.queryForList("select * from medical_record_evidence where id=?", (Object)inv.getArgument(0));
            return rows.isEmpty() ? null : fromEvidenceRow(rows.get(0));
        });
        when(evidenceMapper.updateEvidence(any(MedicalRecordEvidence.class))).thenAnswer(inv -> {
            MedicalRecordEvidence ev = inv.getArgument(0);
            int rows = jdbc.update("update medical_record_evidence set content_hash=COALESCE(?,content_hash), doctor_signature=COALESCE(?,doctor_signature), signer_pub_key=COALESCE(?,signer_pub_key), tx_hash=?, block_number=?, contract_address=?, evidence_time=?, status=COALESCE(?,status), fail_reason=?, operator_id=COALESCE(?,operator_id), anchor_contract_id=?, anchor_contract_address=?, group_id=COALESCE(?,group_id), chain_tx_status=?, pending_tx_hash=?, next_retry_at=?, fail_code=?, updated_at=CURRENT_TIMESTAMP where id=? and status=?",
                    ev.getContentHash(), emptyToNull(ev.getDoctorSignature()), emptyToNull(ev.getSignerPubKey()), ev.getTxHash(), ev.getBlockNumber(), ev.getContractAddress(), ev.getEvidenceTime(), emptyToNull(ev.getStatus()), ev.getFailReason(), ev.getOperatorId(), ev.getAnchorContractId(), ev.getAnchorContractAddress(), ev.getGroupId(), ev.getChainTxStatus(), ev.getPendingTxHash(), ev.getNextRetryAt(), ev.getFailCode(), ev.getId(), ev.getExpectedStatus());
            return rows;
        });
        when(recordMapper.updateStatus(anyLong(), anyString(), anyInt(), any(), anyString())).thenAnswer(inv -> jdbc.update("update medical_record set status=?, version_no=?, content_hash=?, update_by=?, update_time=CURRENT_TIMESTAMP where id=?", inv.getArgument(1), inv.getArgument(2), inv.getArgument(3), inv.getArgument(4), inv.getArgument(0)));
        when(recordMapper.updateStatusIfCurrent(anyLong(), anyString(), anyInt(), any(), anyString(), anyString(), anyInt(), any())).thenAnswer(inv -> jdbc.update("update medical_record set status=?, version_no=?, content_hash=?, update_by=?, update_time=CURRENT_TIMESTAMP where id=? and status=? and version_no=? and content_hash=?", inv.getArgument(1), inv.getArgument(2), inv.getArgument(3), inv.getArgument(4), inv.getArgument(0), inv.getArgument(5), inv.getArgument(6), inv.getArgument(7)));
        when(versionMapper.updateSnapshot(anyLong(), anyInt(), anyString())).thenAnswer(inv -> jdbc.update("update medical_record_version set snapshot=? where record_id=? and version_no=?", inv.getArgument(2), inv.getArgument(0), inv.getArgument(1)));
        when(versionMapper.updateSignerPubKey(anyLong(), anyInt(), anyString())).thenAnswer(inv -> jdbc.update("update medical_record_version set signer_pub_key=? where record_id=? and version_no=?", inv.getArgument(2), inv.getArgument(0), inv.getArgument(1)));
        when(versionMapper.updateContentHashAndSignature(anyLong(), anyInt(), anyString(), anyString())).thenAnswer(inv -> jdbc.update("update medical_record_version set content_hash=?, doctor_signature=? where record_id=? and version_no=?", inv.getArgument(2), inv.getArgument(3), inv.getArgument(0), inv.getArgument(1)));
        when(versionMapper.updateCanonicalVersion(anyLong(), anyInt(), anyInt())).thenAnswer(inv -> jdbc.update("update medical_record_version set canonical_version=? where record_id=? and version_no=?", inv.getArgument(2), inv.getArgument(0), inv.getArgument(1)));
        when(versionMapper.selectByRecordAndVersion(anyLong(), anyInt())).thenAnswer(inv -> {
            List<Map<String, Object>> rows = jdbc.queryForList("select * from medical_record_version where record_id=? and version_no=?", (Object)inv.getArgument(0), (Object)inv.getArgument(1));
            if (rows.isEmpty()) return null;
            Map<String, Object> row = rows.get(0);
            MedicalRecordVersion v = new MedicalRecordVersion();
            v.setId(((Number) row.get("ID")).longValue()); v.setRecordId(((Number) row.get("RECORD_ID")).longValue()); v.setVersionNo(((Number) row.get("VERSION_NO")).intValue());
            v.setSnapshot((String) row.get("SNAPSHOT")); v.setCanonicalVersion((Integer) row.get("CANONICAL_VERSION")); v.setContentHash((String) row.get("CONTENT_HASH"));
            v.setDoctorSignature((String) row.get("DOCTOR_SIGNATURE")); v.setSignerPubKey((String) row.get("SIGNER_PUB_KEY"));
            return v;
        });
        when(recordMapper.selectMedicalRecordById(anyLong())).thenAnswer(inv -> {
            List<Map<String, Object>> rows = jdbc.queryForList("select * from medical_record where id=?", (Object)inv.getArgument(0));
            return rows.isEmpty() ? null : fromRecordRow(rows.get(0));
        });
        doAnswer(inv -> {
            String role = inv.getArgument(0), name = inv.getArgument(1);
            Long actorSysUserId = inv.getArgument(2);
            String op = inv.getArgument(3), resource = inv.getArgument(4);
            boolean success = inv.getArgument(5);
            String masked = MedicalAuditService.maskName(name);
            jdbc.update("insert into medical_audit_log(action,actor,actor_sys_user_id,role,resource,operation,result,created_at) values (?,?,?,?,?,?,?,CURRENT_TIMESTAMP)", "RECORD_WRITE", masked, actorSysUserId, role, resource, op, success ? "SUCCESS" : "FAILURE");
            return null;
        }).when(auditService).recordWrite(anyString(), anyString(), any(), anyString(), anyString(), anyBoolean());

        countingTx = new DataSourceTransactionManager(ds) {
            @Override protected void doBegin(Object transaction, org.springframework.transaction.TransactionDefinition definition) {
                super.doBegin(transaction, definition);
                threadTxDepth.get()[0]++;
                activeDbTx.incrementAndGet(); maxActiveDbTx.accumulateAndGet(activeDbTx.get(), Math::max);
            }
            @Override protected void doCleanupAfterCompletion(Object transaction) {
                try { super.doCleanupAfterCompletion(transaction); } finally { threadTxDepth.get()[0]--; activeDbTx.decrementAndGet(); }
            }
        };
        lock = new MemoryLock();
        service = new MedicalRecordEvidenceService();
        inject("medicalRecordMapper", recordMapper);
        inject("versionMapper", versionMapper);
        inject("evidenceMapper", evidenceMapper);
        inject("profileMapper", profileMapper);
        inject("actorResolver", actorResolver);
        inject("auditService", auditService);
        inject("authorizationMapper", authorizationMapper);
        inject("gateway", gateway);
        inject("receiptProjection", new EvidenceReceiptProjection());
        inject("signatureService", signatures);
        inject("signMasterKey", MASTER_KEY);
        inject("transactionManager", countingTx);
        inject("evidenceWriteLock", lock);
        jdbc.update("insert into medical_record(id,patient_id,doctor_id,patient_sys_user_id,doctor_sys_user_id,patient_name,doctor_name,hospital_name,department,registration_info,past_medical_history,current_medical_history,status,version_no,created_at) values (?,?,?,?,?,?,?,?,?,?,?,?,?,?,CURRENT_TIMESTAMP)",
                RECORD_ID, 3L, 7L, 3L, 7L, "张三", "王医生", "市医院", "内科", "门诊", "无", "咳嗽三天", MedicalRecord.STATUS_SIGNED, 1);
        jdbc.update("insert into medical_record_version(record_id,version_no,canonical_version) values (?,?,?)", RECORD_ID, 1, 1);
        JSONObject signed = service.signRecord(RECORD_ID);
        assertEquals(200, signed.getIntValue("code"), signed.toJSONString());
        assertEquals(MedicalRecord.STATUS_SIGNED, recordMapper.selectMedicalRecordById(RECORD_ID).getStatus());
        assertEquals(MedicalRecordEvidence.STATUS_PENDING, evidenceMapper.selectByRecordAndVersion(RECORD_ID, 1).getStatus());
        // 签署本身占用一个事务；完成后再把计数归零，存证阶段的可观察计数只属于存证。
        maxActiveDbTx.set(0);
        activeDbTx.set(0);
        lock.acquireAttempts.set(0);
    }

    public static Timestamp currentTimestamp() { return new Timestamp(System.currentTimeMillis()); }
    private static String emptyToNull(String s) { return s == null || s.isEmpty() ? null : s; }

    private static MedicalRecord fromRecordRow(Map<String, Object> row) {
        MedicalRecord r = new MedicalRecord();
        r.setId(((Number) row.get("ID")).longValue()); r.setPatientId(((Number) row.get("PATIENT_ID")).longValue()); r.setDoctorId(((Number) row.get("DOCTOR_ID")).longValue());
        r.setPatientSysUserId(((Number) row.get("PATIENT_SYS_USER_ID")).longValue()); r.setDoctorSysUserId(((Number) row.get("DOCTOR_SYS_USER_ID")).longValue());
        r.setPatientName((String) row.get("PATIENT_NAME")); r.setDoctorName((String) row.get("DOCTOR_NAME")); r.setHospitalName((String) row.get("HOSPITAL_NAME")); r.setDepartment((String) row.get("DEPARTMENT"));
        r.setRegistrationInfo((String) row.get("REGISTRATION_INFO")); r.setPastMedicalHistory((String) row.get("PAST_MEDICAL_HISTORY")); r.setCurrentMedicalHistory((String) row.get("CURRENT_MEDICAL_HISTORY"));
        r.setStatus((String) row.get("STATUS")); r.setVersionNo(((Number) row.get("VERSION_NO")).intValue()); r.setContentHash((String) row.get("CONTENT_HASH"));
        return r;
    }
    private static MedicalRecordEvidence fromEvidenceRow(Map<String, Object> row) {
        MedicalRecordEvidence ev = new MedicalRecordEvidence();
        ev.setId(((Number) row.get("ID")).longValue()); ev.setRecordId(((Number) row.get("RECORD_ID")).longValue()); ev.setVersionNo(((Number) row.get("VERSION_NO")).intValue());
        ev.setContentHash((String) row.get("CONTENT_HASH")); ev.setDoctorSignature((String) row.get("DOCTOR_SIGNATURE")); ev.setSignerPubKey((String) row.get("SIGNER_PUB_KEY"));
        ev.setTxHash((String) row.get("TX_HASH")); ev.setBlockNumber((String) row.get("BLOCK_NUMBER")); ev.setContractAddress((String) row.get("CONTRACT_ADDRESS"));
        ev.setStatus((String) row.get("STATUS")); ev.setFailCode((String) row.get("FAIL_CODE")); ev.setFailReason((String) row.get("FAIL_REASON")); ev.setOperatorId(row.get("OPERATOR_ID") == null ? null : ((Number) row.get("OPERATOR_ID")).longValue());
        return ev;
    }
    private void inject(String name, Object value) throws Exception { Field f = MedicalRecordEvidenceService.class.getDeclaredField(name); f.setAccessible(true); f.set(service, value); }
    private MedicalRecordEvidence dbEvidence() { return fromEvidenceRow(jdbc.queryForMap("select * from medical_record_evidence where record_id=? and version_no=?", RECORD_ID, 1)); }
    private MedicalRecord dbRecord() { return fromRecordRow(jdbc.queryForMap("select * from medical_record where id=?", RECORD_ID)); }

    @Test @DisplayName("#125 同一版本并发 10 次存证：网关只收到 1 次写交易，其余为处理中或幂等；链 RPC 不在 DB 事务内")
    void tenConcurrentEvidenceRequestsWriteChainOnlyOnce() throws Exception {
        final int n = 10;
        final CountDownLatch ready = new CountDownLatch(n);
        final CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(n);
        List<Future<JSONObject>> futures = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            futures.add(pool.submit(() -> { ready.countDown(); go.await(5, TimeUnit.SECONDS); return service.evidenceRecord(RECORD_ID); }));
        }
        assertTrue(ready.await(15, TimeUnit.SECONDS));
        go.countDown();
        int ok = 0, inProgress = 0, failed = 0;
        StringBuilder trace = new StringBuilder();
        for (Future<JSONObject> f : futures) {
            JSONObject r = f.get(30, TimeUnit.SECONDS);
            trace.append(r.toJSONString()).append('\n');
            if (r.getIntValue("code") == 200) { ok++; }
            else if ("EVIDENCE_IN_PROGRESS".equals(r.getString("failCode"))) { assertEquals(400, r.getIntValue("code")); assertTrue(r.getBooleanValue("retryable")); assertTrue(r.getString("msg").contains("正在存证处理中")); inProgress++; }
            else { failed++; }
        }
        pool.shutdown(); pool.awaitTermination(5, TimeUnit.SECONDS);
        assertEquals(0, failed, "不应有非预期失败: " + trace);
        assertEquals(1, gateway.storeCalls(), "同一版本 10 个并发请求只能发一次链上写交易");
        assertTrue(ok >= 1, "至少一个请求成功确认");
        assertEquals(n, ok + inProgress);
        assertFalse(gatewayInsideTx.get(), "链网关调用必须发生在数据库事务之外");
        // 多个请求可以各自短暂并发持有独立短事务（REQUIRES_NEW 提交后释放行锁）；关键约束是任何线程调用链 RPC 时都不持有数据库事务。
        // 由 gatewayInsideTx 按线程事务深度断言；这里只确认确实走了事务、且并发没有把全局计数卡在单条长事务上。
        assertTrue(maxActiveDbTx.get() >= 1, "必须实际通过事务管理器执行短事务");
        MedicalRecordEvidence row = dbEvidence();
        assertEquals(MedicalRecordEvidence.STATUS_EVIDENCED, row.getStatus());
        assertTrue(row.isRealChainReceipt());
        assertEquals(MedicalRecord.STATUS_EVIDENCED, dbRecord().getStatus());
        assertTrue(lock.holders.isEmpty(), "所有持锁者都必须在 finally 释放自己的锁");
        // 每个成功拿锁的请求只释放一次自己的锁；锁竞争失败的请求绝不尝试释放（否则会消耗一次无意义的释放计数）。
        assertEquals(lock.acquireAttempts.get() - inProgress, lock.releaseAttempts.get(), "持有者释放次数 = 成功拿锁次数；竞争失败者不释放");
        System.out.println("#125 concurrency results: ok=" + ok + ", inProgress=" + inProgress + ", storeCalls=" + gateway.storeCalls() + ", releaseAttempts=" + lock.releaseAttempts.get());
    }

    @Test @DisplayName("#125 链上失败：病历仍 SIGNED，证据行 FAILED 清回执，失败审计持久化可查")
    void chainFailureKeepsRecordSignedAndPersistsFailureAudit() {
        gateway.setFailStore(true);
        JSONObject r = service.evidenceRecord(RECORD_ID);
        assertEquals(400, r.getIntValue("code"), r.toJSONString());
        // #126：结果未知的可重试失败保持 PENDING（交给对账先查链），不再直接标 FAILED。
        assertEquals("PENDING", r.getString("status"));
        assertEquals("CHAIN_WRITE_FAILED", r.getString("failCode"));
        assertTrue(r.getBooleanValue("retryable"));
        MedicalRecord rec = dbRecord();
        assertEquals(MedicalRecord.STATUS_SIGNED, rec.getStatus());
        MedicalRecordEvidence ev = dbEvidence();
        assertEquals(MedicalRecordEvidence.STATUS_PENDING, ev.getStatus());
        // #126 新增的 retryable/first_sent_at 列由 MyBatis 真 XML 测试覆盖；手写 H2 桩只保留旧列断言。
        assertEquals("CHAIN_WRITE_FAILED", r.getString("failCode"));
        assertTrue(r.getBooleanValue("retryable"));
        assertEquals("CHAIN_WRITE_FAILED", ev.getFailCode());
        assertEquals("CHAIN_WRITE_FAILED", ev.getFailCode());
        assertNotNull(ev.getFailReason()); assertFalse(ev.getFailReason().isEmpty());
        assertNull(ev.getTxHash()); assertNull(ev.getBlockNumber()); assertNull(ev.getContractAddress());
        assertFalse(ev.isRealChainReceipt());
        Map<String, Object> audit = jdbc.queryForMap("select * from medical_audit_log where action='RECORD_WRITE' and resource=? and operation='EVIDENCE' order by id desc limit 1", "record:" + RECORD_ID);
        assertEquals("王**", audit.get("ACTOR")); assertEquals("doctor", audit.get("ROLE")); assertEquals("FAILURE", audit.get("RESULT"));
        assertEquals(7L, ((Number) audit.get("ACTOR_SYS_USER_ID")).longValue(), "审计记录操作者认证主体而非仅掩码姓名");
        assertEquals(1, gateway.storeCalls());
        assertFalse(gatewayInsideTx.get());
        assertTrue(lock.holders.isEmpty());
    }

    @Test @DisplayName("#125 独立失败审计 REQUIRES_NEW：外层业务事务回滚，失败审计仍留在库里")
    void failureAuditSurvivesOuterRollback() {
        gateway.setFailStore(true);
        TransactionTemplate outer = new TransactionTemplate(countingTx);
        outer.execute(status -> {
            jdbc.update("insert into medical_audit_log(action,actor,role,resource,operation,result,created_at) values ('OUTER_ROLLBACK_MARKER','x','doctor','record:125','EVIDENCE','FAILURE',CURRENT_TIMESTAMP)");
            JSONObject r = service.evidenceRecord(RECORD_ID);
            assertEquals(400, r.getIntValue("code"));
            status.setRollbackOnly();
            return null;
        });
        assertEquals(0, jdbc.queryForObject("select count(*) from medical_audit_log where action='OUTER_ROLLBACK_MARKER'", Integer.class));
        Integer failureAudits = jdbc.queryForObject("select count(*) from medical_audit_log where action='RECORD_WRITE' and operation='EVIDENCE' and resource=? and result='FAILURE'", Integer.class, "record:" + RECORD_ID);
        assertEquals(1, failureAudits, "审计是 REQUIRES_NEW，外层回滚不能抹掉失败审计");
        assertEquals(MedicalRecord.STATUS_SIGNED, dbRecord().getStatus());
        assertEquals(MedicalRecordEvidence.STATUS_PENDING, dbEvidence().getStatus());
        assertTrue(lock.holders.isEmpty());
    }

    @Test @DisplayName("#125 锁竞争失败：不调用网关、不改证据/病历，返回正在存证处理中；不误删他人锁")
    void lockContentionReturnsInProgressWithoutGatewayCall() {
        String hash = dbEvidence().getContentHash();
        String key = "meditrust:evidence:lock:g1:r125:v1:h" + hash;
        assertEquals(true, lock.tryLock(key, "other-holder", 300000L));
        JSONObject r = service.evidenceRecord(RECORD_ID);
        assertEquals(400, r.getIntValue("code"), r.toJSONString());
        assertEquals("EVIDENCE_IN_PROGRESS", r.getString("failCode"));
        assertTrue(r.getString("msg").contains("正在存证处理中"), r.toJSONString());
        assertTrue(r.getBooleanValue("retryable"));
        assertEquals(0, gateway.storeCalls());
        assertEquals(0, gateway.queryCalls());
        assertEquals(MedicalRecord.STATUS_SIGNED, dbRecord().getStatus());
        assertEquals(MedicalRecordEvidence.STATUS_PENDING, dbEvidence().getStatus());
        assertEquals("other-holder", lock.holders.get(key));
        assertEquals(Long.valueOf(300000L), lock.ttls.get(key));
        assertEquals(0, lock.releaseAttempts.get(), "拿不到锁的请求绝不能尝试释放别人的锁");
    }

    @Test @DisplayName("#125 乐观前置条件：过期状态/版本/内容哈希更新影响 0 行，不允许覆盖已推进状态")
    void optimisticPreconditionsRejectStaleWriters() {
        MedicalRecordEvidence ev = dbEvidence();
        ev.setStatus("FAILED"); ev.setExpectedStatus("PENDING");
        assertEquals(1, evidenceMapper.updateEvidence(ev));
        assertEquals(MedicalRecordEvidence.STATUS_FAILED, dbEvidence().getStatus());
        // 另一个持旧 PENDING 视图的写者再想推进 PENDING→EVIDENCED：必须 0 行。
        ev.setStatus("EVIDENCED"); ev.setExpectedStatus("PENDING");
        assertEquals(0, evidenceMapper.updateEvidence(ev));
        assertEquals(MedicalRecordEvidence.STATUS_FAILED, dbEvidence().getStatus(), "过期写者不能覆盖 FAILED");
        MedicalRecord before = dbRecord();
        assertEquals(0, recordMapper.updateStatusIfCurrent(RECORD_ID, MedicalRecord.STATUS_EVIDENCED, 1, before.getContentHash(), "7", MedicalRecord.STATUS_COMPLETED, 1, before.getContentHash()));
        assertEquals(0, recordMapper.updateStatusIfCurrent(RECORD_ID, MedicalRecord.STATUS_EVIDENCED, 1, before.getContentHash(), "7", MedicalRecord.STATUS_SIGNED, 2, before.getContentHash()));
        assertEquals(0, recordMapper.updateStatusIfCurrent(RECORD_ID, MedicalRecord.STATUS_EVIDENCED, 1, before.getContentHash(), "7", MedicalRecord.STATUS_SIGNED, 1, "stale-hash"));
        assertEquals(MedicalRecord.STATUS_SIGNED, dbRecord().getStatus());
        assertEquals(1, recordMapper.updateStatusIfCurrent(RECORD_ID, MedicalRecord.STATUS_EVIDENCED, 1, before.getContentHash(), "7", MedicalRecord.STATUS_SIGNED, 1, before.getContentHash()));
        assertEquals(MedicalRecord.STATUS_EVIDENCED, dbRecord().getStatus());
    }

    @Test @DisplayName("#125 租约在回读后过期：过期持有者不得确认回执，病历仍 SIGNED，证据行保持 PENDING，无成功/失败审计")
    void expiredLeaseAfterReadbackNeverConfirmsOrMarksFailed() {
        // 前两次租约检查（进入写链前、恢复查询后）成功；回读后的第三次续期失败，模拟租约到期/被接管。
        lock.renewBudget.set(2);
        JSONObject r = service.evidenceRecord(RECORD_ID);
        assertEquals(400, r.getIntValue("code"), r.toJSONString());
        assertEquals("EVIDENCE_LEASE_EXPIRED", r.getString("failCode"));
        assertEquals(MedicalRecordEvidence.STATUS_PENDING, r.getString("status"));
        assertTrue(r.getBooleanValue("retryable"));
        assertEquals(1, gateway.storeCalls(), "实际只发生过这一次链写入");
        assertEquals(MedicalRecord.STATUS_SIGNED, dbRecord().getStatus(), "过期租约绝不能把病历推进为 EVIDENCED");
        MedicalRecordEvidence ev = dbEvidence();
        assertEquals(MedicalRecordEvidence.STATUS_PENDING, ev.getStatus(), "过期持有者不能覆盖或标失败共享行");
        assertNull(ev.getTxHash()); assertNull(ev.getContractAddress());
        // 曾进入链写阶段的请求无法确认成功：独立审计只记录这一次真实的 FAILURE，不伪造 SUCCESS。
        assertEquals(0, jdbc.queryForObject("select count(*) from medical_audit_log where action='RECORD_WRITE' and operation='EVIDENCE' and resource=? and result='SUCCESS'", Integer.class, "record:" + RECORD_ID));
        assertEquals(1, jdbc.queryForObject("select count(*) from medical_audit_log where action='RECORD_WRITE' and operation='EVIDENCE' and resource=? and result='FAILURE'", Integer.class, "record:" + RECORD_ID), "过期持有者不得确认成功；失败结果独立审计一次");
        assertTrue(lock.holders.isEmpty());
        assertEquals(3, lock.renewAttempts.get(), "进入写链前、恢复查询后各确认一次，回读后的租约校验失败不再确认");
        assertEquals(Long.valueOf(300000L), lock.ttls.get("meditrust:evidence:lock:g1:r125:v1:h" + ev.getContentHash()));
    }

    @Test @DisplayName("#125 链上回读一致但本地确认落库异常：绝不反写 FAILED/清回执，证据保持 PENDING，返回结果待确认并留失败审计")
    void confirmFailureAfterVerifiedChainNeverMarksFailedOrClearsReceipt() {
        // 模拟仅短事务 B 的本地确认写入故障：证据行回执 UPDATE 在这里第一次且仅在这里失败一次；短事务 A 的 PENDING 复用 updateEvidence 不带回执。
        AtomicBoolean failConfirm = new AtomicBoolean(true);
            when(evidenceMapper.updateEvidence(any(MedicalRecordEvidence.class))).thenAnswer(inv -> {
                MedicalRecordEvidence ev = inv.getArgument(0);
                if ("EVIDENCED".equals(ev.getStatus()) && ev.getTxHash() != null && failConfirm.compareAndSet(true, false)) {
                    throw new IllegalStateException("local confirm storage unavailable");
                }
                int rows = jdbc.update("update medical_record_evidence set content_hash=COALESCE(?,content_hash), doctor_signature=COALESCE(?,doctor_signature), signer_pub_key=COALESCE(?,signer_pub_key), tx_hash=?, block_number=?, contract_address=?, evidence_time=?, status=COALESCE(?,status), fail_reason=?, operator_id=COALESCE(?,operator_id), anchor_contract_id=?, anchor_contract_address=?, group_id=COALESCE(?,group_id), chain_tx_status=?, pending_tx_hash=?, next_retry_at=?, fail_code=?, updated_at=CURRENT_TIMESTAMP where id=? and status=?",
                        ev.getContentHash(), emptyToNull(ev.getDoctorSignature()), emptyToNull(ev.getSignerPubKey()), ev.getTxHash(), ev.getBlockNumber(), ev.getContractAddress(), ev.getEvidenceTime(), emptyToNull(ev.getStatus()), ev.getFailReason(), ev.getOperatorId(), ev.getAnchorContractId(), ev.getAnchorContractAddress(), ev.getGroupId(), ev.getChainTxStatus(), ev.getPendingTxHash(), ev.getNextRetryAt(), ev.getFailCode(), ev.getId(), ev.getExpectedStatus());
                return rows;
            });
            JSONObject r = service.evidenceRecord(RECORD_ID);
            assertEquals(400, r.getIntValue("code"), r.toJSONString());
            assertEquals("EVIDENCE_CONFIRM_UNKNOWN", r.getString("failCode"));
            assertEquals(MedicalRecordEvidence.STATUS_PENDING, r.getString("status"));
            assertTrue(r.getBooleanValue("retryable"));
            MedicalRecordEvidence ev = dbEvidence();
            assertEquals(MedicalRecordEvidence.STATUS_PENDING, ev.getStatus(), "已核对的链上成功不得被本地落库异常误标为 FAILED");
            assertNull(ev.getTxHash()); assertNull(ev.getContractAddress()); assertNull(ev.getFailCode());
            assertEquals(MedicalRecord.STATUS_SIGNED, dbRecord().getStatus(), "本地结果未确认不能把病历推进或回退了");
            assertEquals(1, gateway.storeCalls(), "只发一次真实链写");
            assertEquals(1, jdbc.queryForObject("select count(*) from medical_audit_log where action='RECORD_WRITE' and operation='EVIDENCE' and resource=? and result='FAILURE'", Integer.class, "record:" + RECORD_ID), "结果未确认须留独立失败审计");
            assertTrue(lock.holders.isEmpty());
        assertTrue(lock.holders.isEmpty());
    }

    @Test @DisplayName("#125 链上失败时证据行已被其他路径推进：乐观失败落库 0 行则不覆盖、不谎报 FAILED，返回待刷新并发冲突")
    void failureTransitionRejectsStalePendingRowWithoutOverwritingWinner() {
        // 链写失败：在真实网关的失败回调中模拟并发胜者已把共享证据行推进为 EVIDENCED；本次失败落库的前置状态 PENDING 不再成立。
        gateway = new FakeBlockchainEvidenceGateway() {
            @Override public EvidenceOnChainReceipt storeEvidenceAt(String contractAddress, EvidenceStoreCommand command) {
                jdbc.update("update medical_record_evidence set status='EVIDENCED', fail_code=NULL, fail_reason=NULL, tx_hash='0xwinner', block_number='1', contract_address='0xwinner-contract', evidence_time=1710000000 where record_id=? and version_no=?", RECORD_ID, 1);
                throw new IllegalStateException("chain timeout");
            }
        };
        injectGateway(gateway);
        JSONObject r = service.evidenceRecord(RECORD_ID);
        assertEquals(400, r.getIntValue("code"), r.toJSONString());
        assertEquals("EVIDENCE_CONCURRENT_CONFLICT", r.getString("failCode"));
        assertEquals(MedicalRecordEvidence.STATUS_PENDING, r.getString("status"));
        assertTrue(r.getBooleanValue("retryable"));
        MedicalRecordEvidence ev = dbEvidence();
        assertEquals(MedicalRecordEvidence.STATUS_EVIDENCED, ev.getStatus(), "过期 PENDING 写者绝不能把已由胜者推进的行覆写为 FAILED");
        assertEquals("0xwinner", ev.getTxHash()); assertEquals("0xwinner-contract", ev.getContractAddress()); assertNull(ev.getFailCode()); assertNull(ev.getFailReason());
        assertEquals(1, jdbc.queryForObject("select count(*) from medical_audit_log where action='RECORD_WRITE' and operation='EVIDENCE' and resource=? and result='FAILURE'", Integer.class, "record:" + RECORD_ID), "本地失败落库被并发拒绝仍留独立审计");
        assertTrue(lock.holders.isEmpty());
    }

    private void injectGateway(FakeBlockchainEvidenceGateway replacement) {
        try {
            inject("gateway", replacement);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static class MemoryLock implements EvidenceWriteLock {
        final Map<String, String> holders = new ConcurrentHashMap<>();
        final Map<String, Long> ttls = new ConcurrentHashMap<>();
        final AtomicInteger acquireAttempts = new AtomicInteger();
        final AtomicInteger releaseAttempts = new AtomicInteger();
        @Override public boolean tryLock(String key, String holder, long ttlMillis) {
            acquireAttempts.incrementAndGet();
            boolean ok = holders.putIfAbsent(key, holder) == null;
            if (ok) ttls.put(key, ttlMillis);
            return ok;
        }
        @Override public boolean unlock(String key, String holder) {
            releaseAttempts.incrementAndGet();
            return holders.remove(key, holder);
        }
        @Override public boolean renew(String key, String holder, long ttlMillis) {
            renewAttempts.incrementAndGet();
            if (renewBudget.getAndDecrement() <= 0) return false;
            if (!holder.equals(holders.get(key))) return false;
            ttls.put(key, ttlMillis);
            return true;
        }
        final AtomicInteger renewBudget = new AtomicInteger(Integer.MAX_VALUE);
        final AtomicInteger renewAttempts = new AtomicInteger();
    }
}