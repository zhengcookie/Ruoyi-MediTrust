package com.ruoyi.system.service.impl;

import com.ruoyi.system.domain.MedicalActor;
import com.ruoyi.system.domain.MedicalRecord;
import com.ruoyi.system.domain.MedicalRecordEvidence;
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
import com.ruoyi.system.service.MedicalRecordCanonicalizer;
import com.ruoyi.system.service.MedicalRecordEvidenceService;
import com.ruoyi.system.service.MedicalRecordHasher;
import com.ruoyi.system.service.blockchain.BlockchainEvidenceGateway;
import com.ruoyi.system.service.blockchain.ChainTransactionReceipt;
import com.ruoyi.system.service.blockchain.EvidenceOnChainReceipt;
import com.ruoyi.system.service.blockchain.EvidenceReceiptProjection;
import com.ruoyi.system.service.blockchain.EvidenceStoreCommand;
import com.ruoyi.system.service.blockchain.TrackedEvidenceGateway;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;

import java.lang.reflect.Field;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.HashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * #126：真实 MyBatis 生产 XML + H2(MySQL 模式) 行，验证后台对账的确认 / 回滚不重发 / 宽限期 / 有限退避重试 /
 * 多实例批次锁 / 失败不清旧已确认 tx_hash / pending_tx_hash 转正 / 接口稳定 failCode+retryable。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class Issue126ReconcileSqlTest {
    private static final String MASTER_KEY = "0123456789abcdef0123456789abcdef";
    private static final String CONTRACT = "0x1234567890abcdef1234567890abcdef12345678";
    private static final String TX_PENDING = "0x" + "ab".repeat(32);
    private static final String TX_CONFIRMED = "0x" + "cd".repeat(32);

    @Mock private MedicalRecordMapper recordMapper;
    @Mock private MedicalRecordVersionMapper versionMapper;
    @Mock private MedicalUserProfileMapper profileMapper;
    @Mock private MedicalActorResolver actorResolver;
    @Mock private MedicalRecordAuthorizationMapper authorizationMapper;
    @Mock private MedicalAuditService auditService;

    private javax.sql.DataSource ds;
    private JdbcTemplate jdbc;
    private SqlSession session;
    private MedicalRecordEvidenceMapper evidenceMapper;
    private DataSourceTransactionManager txManager;
    private ScriptedChainGateway gateway;
    private MemoryLock lock;
    private MutableClockService service;
    private EvidenceReconciliationTask task;
    private DoctorSignatureService signatures;
    private String hash, signature, pubKey;

    static class MutableClockService extends MedicalRecordEvidenceService {
        long now = 1_800_000_000_000L;
        @Override protected long nowMillis() { return now; }
    }

    /** 可编排的链：按交易哈希返回回执 / 按存证键返回回读；写入时可选“已成功但抛超时”。 */
    static class ScriptedChainGateway implements TrackedEvidenceGateway {
        Map<String, ChainTransactionReceipt> receipts = new java.util.HashMap<>();
        final Map<String, EvidenceOnChainReceipt> stored = new ConcurrentHashMap<>();
        final List<String> storeLog = new ArrayList<>();
        volatile ChainTransactionReceipt nextReceipt;
        volatile boolean throwTimeoutAfterStore;
        volatile boolean throwTimeoutBeforeAnything;
        volatile boolean throwOnTrackedBeforeBroadcast;
        volatile boolean throwOnObserver;
        volatile boolean preSignUnavailable;
        volatile boolean hideReceipt;
        volatile boolean revertOnStore;
        volatile boolean revertReceiptOnly;
        volatile boolean noEventFallbackTx;
        volatile String eventScannedTxHash;
        volatile Integer lastReceiptGroup;
        volatile boolean skipTrackingObserver;
        volatile boolean corruptStoredOnWrite;
        private long seq;
        private String forcedTx;

        String key(String addr, Long r, Integer v, String h) { return addr.toLowerCase() + "|" + r + "|" + v + "|" + h; }

        private synchronized EvidenceOnChainReceipt doStore(Integer group, String addr, EvidenceStoreCommand cmd) {
            storeLog.add(addr + "|" + cmd.getRecordId() + "|" + cmd.getVersionNo());
            if (throwTimeoutBeforeAnything) throw new IllegalStateException("connect timed out");
            seq++;
            String tx = forcedTx != null ? forcedTx : "0x" + String.format("%064x", 0x126000L + seq);
            forcedTx = null;
            EvidenceOnChainReceipt r = new EvidenceOnChainReceipt();
            r.setTxHash(tx); r.setBlockNumber(String.valueOf(seq)); r.setContractAddress(addr);
            r.setEvidenceTime(1_800_000_000L + seq); r.setStatus("EVIDENCED");
            r.setContentHash(cmd.getContentHash()); r.setDoctorSignature(cmd.getDoctorSignature()); r.setSignerPubKey(cmd.getSignerPubKey());
            stored.put(key(addr, cmd.getRecordId(), cmd.getVersionNo(), cmd.getContentHash()), r);
            if (corruptStoredOnWrite) { r.setContentHash("tampered-on-chain-" + seq); }
            ChainTransactionReceipt cr = new ChainTransactionReceipt();
            cr.setTxHash(tx); cr.setTo(addr); cr.setBlockNumber(String.valueOf(seq));
            cr.setStatus(revertOnStore ? "0x1" : "0x0");
            if (!hideReceipt) receipts.put(tx, cr);
            if (throwTimeoutAfterStore) throw new IllegalStateException("request timed out after node accepted tx");
            EvidenceOnChainReceipt out = copy(r);
            if (revertOnStore) out.setStatus("0x1");
            return out;
        }

        private EvidenceOnChainReceipt copy(EvidenceOnChainReceipt s) {
            EvidenceOnChainReceipt o = new EvidenceOnChainReceipt();
            o.setTxHash(s.getTxHash()); o.setBlockNumber(s.getBlockNumber()); o.setContractAddress(s.getContractAddress());
            o.setEvidenceTime(s.getEvidenceTime()); o.setStatus(s.getStatus()); o.setContentHash(s.getContentHash());
            o.setDoctorSignature(s.getDoctorSignature()); o.setSignerPubKey(s.getSignerPubKey()); return o;
        }

        @Override public EvidenceOnChainReceipt storeEvidence(EvidenceStoreCommand cmd) {
            return doStore(null, "0xfake-evidence", cmd);
        }
        @Override public EvidenceOnChainReceipt storeEvidenceAt(String addr, EvidenceStoreCommand cmd) { return doStore(null, addr, cmd); }
        @Override public EvidenceOnChainReceipt storeEvidenceAt(Integer g, String addr, EvidenceStoreCommand cmd) { return doStore(g, addr, cmd); }
        @Override public EvidenceOnChainReceipt storeEvidenceTrackingPendingHash(Integer g, String addr, EvidenceStoreCommand cmd, Consumer<String> observer) {
            if (throwOnTrackedBeforeBroadcast) throw new IllegalStateException("rpc connection refused before broadcast");
            if (throwOnObserver) throw new IllegalStateException("observer persistence unavailable");
            if (preSignUnavailable) throw new com.ruoyi.system.service.blockchain.PreBroadcastEvidenceException("pre-sign unavailable", new IllegalStateException("no blockLimit"));
            if (throwTimeoutBeforeAnything) throw new IllegalStateException("connect timed out");
            String predicted = "0x" + String.format("%064x", 0x126000L + seq + 1);
            if (observer != null && !skipTrackingObserver) observer.accept(predicted);
            forcedTx = predicted;
            return doStore(g, addr, cmd);
        }
        @Override public ChainTransactionReceipt queryTransactionReceipt(String hash) {
            if (hash == null) return null;
            return receipts.get(hash);
        }
        @Override public ChainTransactionReceipt queryTransactionReceipt(Integer group, String hash) {
            lastReceiptGroup = group;
            return queryTransactionReceipt(hash);
        }
        @Override public EvidenceOnChainReceipt queryEvidence(Long r, Integer v, String h) { return queryEvidenceAt("0xfake-evidence", r, v, h); }
        @Override public EvidenceOnChainReceipt queryEvidenceAt(String addr, Long r, Integer v, String h) {
            EvidenceOnChainReceipt x = stored.get(key(addr, r, v, h));
            EvidenceOnChainReceipt o = new EvidenceOnChainReceipt();
            if (x == null) { o.setStatus("NOT_FOUND"); return o; }
            return copy(x);
        }
        @Override public EvidenceOnChainReceipt queryEvidenceWithTx(Long r, Integer v, String h) { return queryEvidenceAt("0xfake-evidence", r, v, h); }
        @Override public EvidenceOnChainReceipt queryEvidenceWithTxAt(Integer g, String addr, Long r, Integer v, String h) {
            EvidenceOnChainReceipt o = queryEvidenceAt(addr, r, v, h);
            if ("EVIDENCED".equals(o.getStatus()) && !noEventFallbackTx && eventScannedTxHash != null) {
                o.setTxHash(eventScannedTxHash);
                o.setBlockNumber("9");
            }
            return o;
        }
    }

    static class MemoryLock implements EvidenceWriteLock {
        final Map<String, String> holders = new ConcurrentHashMap<>();
        final AtomicInteger acquireAttempts = new AtomicInteger();
        volatile String lastKey;
        @Override public boolean tryLock(String key, String holder, long ttl) {
            lastKey = key;
            acquireAttempts.incrementAndGet();
            return holders.putIfAbsent(key, holder) == null;
        }
        @Override public boolean unlock(String key, String holder) { return holders.remove(key, holder); }
    }

    public static Timestamp sysdate() { return new Timestamp(System.currentTimeMillis()); }

    @BeforeEach
    void setUp() throws Exception {
        // H2 2.3.232 把 MySQL sysdate() 解析为保留时间字面量并报语法错（别名/NON_KEYWORDS/引号别名均无效）。
        // 仅测试夹具的连接层把 sysdate() 字面改写为 NOW()；其余 SQL 原样执行，仍由真实 MyBatis 生产 XML 生成并执行。
        final String jdbcUrl = "jdbc:h2:mem:issue126_" + System.nanoTime() + ";MODE=MySQL;DB_CLOSE_DELAY=-1";
        final JdbcDataSource raw = new JdbcDataSource();
        raw.setURL(jdbcUrl);
        raw.setUser("sa");
        ds = new SysdateDataSource(raw);
        jdbc = new JdbcTemplate(ds);
        jdbc.execute("CREATE TABLE medical_record_evidence (id BIGINT AUTO_INCREMENT PRIMARY KEY, record_id BIGINT, version_no INT, content_hash VARCHAR(128), doctor_signature CLOB, signer_pub_key CLOB, tx_hash VARCHAR(128), block_number VARCHAR(64), contract_address VARCHAR(128), evidence_time BIGINT, status VARCHAR(20), fail_reason VARCHAR(500), operator_id BIGINT, anchor_contract_id BIGINT, anchor_contract_address VARCHAR(128), group_id INT, chain_tx_status VARCHAR(32), pending_tx_hash VARCHAR(128), retry_count INT, next_retry_at TIMESTAMP, fail_code VARCHAR(64), first_sent_at TIMESTAMP, retryable TINYINT(1), created_at TIMESTAMP, updated_at TIMESTAMP)");
        jdbc.execute("CREATE TABLE medical_record (id BIGINT PRIMARY KEY, status VARCHAR(32), version_no INT, content_hash VARCHAR(128), doctor_sys_user_id BIGINT, update_by VARCHAR(64), update_time TIMESTAMP)");
        jdbc.execute("CREATE TABLE medical_audit_log (id BIGINT AUTO_INCREMENT PRIMARY KEY, action VARCHAR(64), actor VARCHAR(64), actor_sys_user_id BIGINT, role VARCHAR(32), resource VARCHAR(128), operation VARCHAR(64), result VARCHAR(16), created_at TIMESTAMP)");
        SqlSessionFactoryBean fb = new SqlSessionFactoryBean();
        fb.setDataSource(ds);
        fb.setMapperLocations(new PathMatchingResourcePatternResolver().getResources("classpath:mapper/system/MedicalRecordEvidenceMapper.xml"));
        SqlSessionFactory factory = fb.getObject();
        session = factory.openSession(true);
        evidenceMapper = session.getMapper(MedicalRecordEvidenceMapper.class);
        txManager = new DataSourceTransactionManager(ds);

        gateway = new ScriptedChainGateway();
        lock = new MemoryLock();
        signatures = new DoctorSignatureService();
        DoctorSignatureService.KeyMaterial km = signatures.generateKeyMaterial(MASTER_KEY);
        pubKey = km.getPublicKeyBase64();
        service = new MutableClockService();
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
        inject("transactionManager", txManager);
        inject("evidenceWriteLock", lock);

        when(recordMapper.selectMedicalRecordById(anyLong())).thenAnswer(inv -> {
            List<Map<String, Object>> rows = jdbc.queryForList("select * from medical_record where id=?", (Object) inv.getArgument(0));
            if (rows.isEmpty()) return null;
            Map<String, Object> row = rows.get(0);
            MedicalRecord r = new MedicalRecord();
            r.setId(((Number) row.get("ID")).longValue()); r.setStatus((String) row.get("STATUS"));
            r.setVersionNo(((Number) row.get("VERSION_NO")).intValue()); r.setContentHash((String) row.get("CONTENT_HASH"));
            r.setDoctorSysUserId(((Number) row.get("DOCTOR_SYS_USER_ID")).longValue());
            return r;
        });
        when(recordMapper.updateStatusIfCurrent(anyLong(), anyString(), anyInt(), any(), anyString(), anyString(), anyInt(), any())).thenAnswer(inv ->
                jdbc.update("update medical_record set status=?, version_no=?, content_hash=?, update_by=?, update_time=CURRENT_TIMESTAMP where id=? and status=? and version_no=? and content_hash=?",
                        inv.getArgument(1), inv.getArgument(2), inv.getArgument(3), inv.getArgument(4), inv.getArgument(0), inv.getArgument(5), inv.getArgument(6), inv.getArgument(7)));
        org.mockito.Mockito.doAnswer(inv -> {
            jdbc.update("insert into medical_audit_log(action,actor,role,resource,operation,result,created_at) values ('RECORD_WRITE',?,?,?,?,?,CURRENT_TIMESTAMP)",
                    inv.getArgument(1), inv.getArgument(0), String.valueOf((Object) inv.getArgument(3)), inv.getArgument(2),
                    Boolean.TRUE.equals(inv.getArgument(4)) ? "SUCCESS" : "FAILURE");
            return null;
        }).when(auditService).recordWrite(anyString(), anyString(), anyString(), anyString(), anyBoolean());

        org.mockito.Mockito.doAnswer(inv -> {
            jdbc.update("insert into medical_audit_log(action,actor,actor_sys_user_id,role,resource,operation,result,created_at) values ('RECORD_WRITE',?,?,?,?,?,?,CURRENT_TIMESTAMP)",
                    inv.getArgument(1), inv.getArgument(2), inv.getArgument(0), inv.getArgument(4), inv.getArgument(3),
                    Boolean.TRUE.equals(inv.getArgument(5)) ? "SUCCESS" : "FAILURE");
            return null;
        }).when(auditService).recordWrite(anyString(), anyString(), any(), anyString(), anyString(), anyBoolean());

        // sign a real canonical fixture so signature verification passes
        MedicalRecord record = new MedicalRecord();
        record.setId(126L); record.setPatientId(1L); record.setDoctorId(2L); record.setPatientSysUserId(11L); record.setDoctorSysUserId(12L);
        record.setPatientName("张三"); record.setDoctorName("王医生"); record.setHospitalName("市医院"); record.setDepartment("内科");
        record.setRegistrationInfo("门诊"); record.setPastMedicalHistory("无"); record.setCurrentMedicalHistory("咳嗽三天");
        record.setStatus(MedicalRecord.STATUS_SIGNED); record.setVersionNo(1);
        hash = MedicalRecordHasher.hash(record, MedicalRecordHasher.CANONICAL_V1);
        signature = signatures.sign(hash, km.getPrivateKeyCipher(), MASTER_KEY);
        assertTrue(signatures.verify(hash, signature, pubKey));
        record.setContentHash(hash);
        jdbc.update("insert into medical_record(id,status,version_no,content_hash,doctor_sys_user_id) values (126,'SIGNED',1,?,12)", hash);
        jdbc.update("insert into medical_record_evidence(record_id,version_no,content_hash,doctor_signature,signer_pub_key,operator_id,group_id,anchor_contract_address,status,fail_code,fail_reason,retry_count,first_sent_at,next_retry_at,retryable,pending_tx_hash,created_at,updated_at) values (126,1,?,?,?,?,1,?,'PENDING',NULL,NULL,0,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,1,NULL,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)",
                hash, signature, pubKey, 7L, CONTRACT);

        // wire task (only evidenceService dependency; mapper comes from MyBatis production interface)
        task = new EvidenceReconciliationTask();
        injectTask("evidenceMapper", evidenceMapper);
        injectTask("evidenceService", service);
        injectTask("evidenceWriteLock", lock);
        setField(task, "enabled", true); setField(task, "batchSize", 50); setField(task, "batchLockTtlMillis", 240000L);
    }

    @AfterEach
    void tearDown() { if (session != null) session.close(); }

    private void inject(String name, Object v) throws Exception { setField(service, name, v); }
    private void injectTask(String name, Object v) throws Exception { setField(task, name, v); }
    private static void setField(Object target, String name, Object v) throws Exception {
        Class<?> c = target.getClass();
        while (c != null) {
            try { Field f = c.getDeclaredField(name); f.setAccessible(true); f.set(target, v); return; }
            catch (NoSuchFieldException e) { c = c.getSuperclass(); }
        }
        throw new NoSuchFieldException(name + " on " + target.getClass());
    }
    private MedicalRecordEvidence row() throws Exception { return evidenceMapper.selectByRecordAndVersion(126L, 1); }
    private void setRow(String set, Object... args) {
        StringBuilder sql = new StringBuilder("update medical_record_evidence set " + set + " where record_id=126");
        jdbc.update(sql.toString(), args);
    }
    private String recordStatus() { return jdbc.queryForObject("select status from medical_record where id=126", String.class); }

    @Test
    @DisplayName("#126 首次发送超时但链上已成功：首次 PENDING 写 pending_tx_hash，对账后自动 EVIDENCED 且不新发交易")
    void timeoutAfterChainSuccessStaysPendingThenReconcileConfirmsWithoutResend() throws Exception {
        gateway.throwTimeoutAfterStore = true;
        PendingMarker h = pendingViaTrackedWrite();
        assertTrue(h.started, "首次观察者应已写入 pending_tx_hash");
        MedicalRecordEvidence pending = row();
        assertEquals("PENDING", pending.getStatus(), "首次超时不得直接置 EVIDENCED");
        assertEquals("SIGNED", recordStatus());
        assertNull(pending.getTxHash(), "未确认不得把 pending_tx_hash 转正到 tx_hash");
        assertNotNull(pending.getPendingTxHash(), "进行中交易哈希必须写入独立 pending_tx_hash");
        String submittedTx = pending.getPendingTxHash();
        assertEquals(1, gateway.storeLog.size());
        String submittedAnonHash = gateway.storeLog.get(0);

        gateway.throwTimeoutAfterStore = false;
        service.now += 61_000L;
        assertEquals(1, task.runBatch(), "对账应推进该行");
        MedicalRecordEvidence done = row();
        assertEquals("EVIDENCED", done.getStatus());
        assertEquals("EVIDENCED", recordStatus());
        assertNull(done.getPendingTxHash(), "确认成功后 pending_tx_hash 转正并清空");
        assertEquals(submittedTx, done.getTxHash(), "确认成功后 tx_hash 即原 pending_tx_hash");
        assertEquals(CONTRACT, done.getContractAddress());
        assertEquals(1, gateway.storeLog.size(), "对账自动确认绝不新发交易");
        assertEquals(submittedAnonHash, gateway.storeLog.get(0));
        Integer successAudits = jdbc.queryForObject("select count(*) from medical_audit_log where result='SUCCESS' and resource='record:126'", Integer.class);
        assertEquals(1, successAudits, "对账确认写系统成功审计");
    }

    // helper returning whether tracked observer ran (we simulate service write path via Task-less tracked call)
    static class PendingMarker { boolean started; }

    private PendingMarker pendingViaTrackedWrite() {
        PendingMarker h = new PendingMarker();
        EvidenceStoreCommand cmd = new EvidenceStoreCommand();
        cmd.setRecordId(126L); cmd.setVersionNo(1); cmd.setContentHash(hash); cmd.setDoctorSignature(signature); cmd.setSignerPubKey(pubKey);
        try {
            gateway.storeEvidenceTrackingPendingHash(1, CONTRACT, cmd, predicted -> {
                jdbc.update("update medical_record_evidence set pending_tx_hash=?, first_sent_at=CURRENT_TIMESTAMP, retry_count=0, retryable=1 where record_id=126", predicted);
                h.started = true;
            });
        } catch (IllegalStateException expected) {
            assertEquals("request timed out after node accepted tx", expected.getMessage());
        }
        return h;
    }

    @Test
    @DisplayName("#126 revert/非0 回执：对账标 FAILED retryable=false，且绝不自动重发")
    void revertReceiptFailsClosedWithoutResend() throws Exception {
        gateway.revertOnStore = true;
        pendingViaTrackedWrite();
        // 首次同步返回非 0 回执应已是 FAILED(retryable=false)；这里重放成 PENDING 行验证对账分支
        setRow("status='PENDING', retry_count=1, first_sent_at=?, next_retry_at=?, retryable=1", new Timestamp(service.now - 120_000L), new Timestamp(service.now - 60_000L));
        service.now += 61_000L;
        assertEquals(1, task.runBatch());
        MedicalRecordEvidence revoked = row();
        assertEquals("FAILED", revoked.getStatus());
        assertEquals("RECEIPT_REVERT", revoked.getFailCode());
        assertFalse(revoked.getRetryable());
        assertNull(revoked.getTxHash());
        assertEquals(1, gateway.storeLog.size(), "revert 回执后绝不自动重发");
        assertEquals("SIGNED", recordStatus());
    }

    @Test
    @DisplayName("#126 宽限期内不重发；超宽限后退避递增、封顶 30 分钟，最多自动重试 3 次后转人工")
    void graceProtectionBackoffCapAndMaxAutoRetries() throws Exception {
        // 每次重试都"请求超时且回执查不到"，验证退避与上限而非立刻被同步回执确认
        gateway.hideReceipt = true;
        gateway.throwTimeoutAfterStore = true;
        // 对账行直接已到宽限期末端，单次到期即计入一次真实广播的自动重试
        // （审计 mock 用 put 写入三列，其中 actor_sys_user_id 为 null，故改用允许 null 的有序 Map）
        gateway.receipts = new java.util.HashMap<>();
        // 没有任何回执，首次发送在 t0
        setRow("pending_tx_hash=?, first_sent_at=?, next_retry_at=?, retry_count=0", TX_PENDING, new Timestamp(service.now), new Timestamp(service.now + 60_000L));
        long t0 = service.now;
        assertEquals(0, task.runBatch(), "宽限期内只观察，不推进不重发");
        assertEquals(0, gateway.storeLog.size());
        assertEquals("PENDING", row().getStatus());

        // 超宽限 + 1秒：第一次自动重试发送（退避基数 60s 已到）
        service.now = t0 + 61_000L;
        assertEquals(1, task.runBatch());
        MedicalRecordEvidence after1 = row();
        assertEquals(1, gateway.storeLog.size());
        assertEquals(1, after1.getRetryCount());
        assertEquals("PENDING", after1.getStatus());
        assertNotEquals(TX_PENDING, after1.getPendingTxHash(), "重试产生新的进行中哈希，旧失败哈希留在独立字段");
        long interval1 = after1.getNextRetryAt().getTime() - service.now;
        assertEquals(60_000L, interval1, "第1次重试后下一次退避=base=60s");

        // 到点前不重试
        service.now += 59_000L;
        assertEquals(0, task.runBatch(), "退避间隔未到不重发");
        assertEquals(1, gateway.storeLog.size());
        // 到点第二次重试：下一次间隔 120s
        service.now += 1_000L;
        assertEquals(1, task.runBatch());
        MedicalRecordEvidence after2 = row();
        assertEquals(2, after2.getRetryCount());
        assertEquals(120_000L, after2.getNextRetryAt().getTime() - service.now, "第2次重试后下一次退避=base*2=120s");
        // 第三次
        service.now = after2.getNextRetryAt().getTime();
        assertEquals(1, task.runBatch());
        MedicalRecordEvidence after3 = row();
        assertEquals(3, after3.getRetryCount());
        assertEquals("PENDING", after3.getStatus());
        assertEquals(240_000L, after3.getNextRetryAt().getTime() - service.now, "第3次重试后下一次退避=base*2^2=240s");
        assertEquals(3, gateway.storeLog.size(), "最多自动重试3次");
        // 超过最后一次退避：不再重发，转人工 FAILED retryable=false + 稳定失败码
        service.now = after3.getNextRetryAt().getTime();
        assertEquals(1, task.runBatch());
        MedicalRecordEvidence exhausted = row();
        assertEquals("FAILED", exhausted.getStatus());
        assertEquals("MAX_RETRY_EXCEEDED", exhausted.getFailCode());
        assertFalse(exhausted.getRetryable());
        assertNull(exhausted.getPendingTxHash());
        assertEquals(3, gateway.storeLog.size(), "达到上限后绝不进行第4次自动重发");
        assertEquals("SIGNED", recordStatus());
        // 退避配置上限：封顶 30 分钟
        assertEquals(60_000L, service.retryBackoffMillis(1));
        assertEquals(120_000L, service.retryBackoffMillis(2));
        assertEquals(240_000L, service.retryBackoffMillis(3));
        assertEquals(480_000L, service.retryBackoffMillis(4));
        assertEquals(960_000L, service.retryBackoffMillis(5));
        assertEquals(1_800_000L, service.retryBackoffMillis(6), "封顶30分钟");
        assertEquals(1_800_000L, service.retryBackoffMillis(20));
    }

    @Test
    @DisplayName("#126 审查回归：预签名/广播前失败也计入重试预算并退避，超过 3 次转人工")
    void preBroadcastTrackedFailureIsBoundedByRetryBudget() throws Exception {
        gateway.throwTimeoutAfterStore = true;
        gateway.throwOnTrackedBeforeBroadcast = true;
        setRow("pending_tx_hash=?, first_sent_at=?, next_retry_at=?, retry_count=0", TX_PENDING, new Timestamp(service.now - 120_000L), new Timestamp(service.now - 1_000L));
        // 第 1 次自动重试：广播前连接失败 → 仍算一次尝试，PENDING 可重试，下一次 = base 60s
        task.runBatch();
        MedicalRecordEvidence after1 = row();
        assertEquals("PENDING", after1.getStatus(), "广播前失败保持 PENDING 待重试");
        assertEquals(Integer.valueOf(1), after1.getRetryCount(), "一次自动重试尝试（无论广播是否发出）计入 retry_count");
        assertEquals(Boolean.TRUE, after1.getRetryable());
        assertEquals(TX_PENDING, after1.getPendingTxHash(), "预签名观察者未被调用，旧 pending 哈希保持不变");
        assertEquals("CHAIN_WRITE_FAILED", after1.getFailCode(), "失败码稳定");
        assertEquals(60_000L, after1.getNextRetryAt().getTime() - service.now, "第1次尝试后按 base=60s 退避");
        assertEquals(0, gateway.storeLog.size());
        // 到期前不重试
        service.now += 59_000L;
        assertEquals(0, task.runBatch());
        assertEquals(Integer.valueOf(1), row().getRetryCount());
        // 第 2 次到期：仍广播前失败 → 退避 120s
        service.now += 1_000L;
        task.runBatch();
        MedicalRecordEvidence after2 = row();
        assertEquals(Integer.valueOf(2), after2.getRetryCount());
        assertEquals(120_000L, after2.getNextRetryAt().getTime() - service.now, "第2次尝试后按 base*2=120s 退避");
        // 第 3 次到期：仍失败 → 退避 240s，达到自动重试上限
        service.now = after2.getNextRetryAt().getTime();
        task.runBatch();
        MedicalRecordEvidence after3 = row();
        assertEquals(Integer.valueOf(3), after3.getRetryCount());
        assertEquals(240_000L, after3.getNextRetryAt().getTime() - service.now, "第3次尝试后按 base*2^2=240s 退避");
        assertEquals("PENDING", after3.getStatus());
        // 第 4 次到期：不再发送/重试，转人工 FAILED retryable=false + 稳定失败码
        service.now = after3.getNextRetryAt().getTime();
        task.runBatch();
        MedicalRecordEvidence exhausted = row();
        assertEquals("FAILED", exhausted.getStatus());
        assertEquals("MAX_RETRY_EXCEEDED", exhausted.getFailCode());
        assertEquals(Boolean.FALSE, exhausted.getRetryable());
        assertNull(exhausted.getPendingTxHash());
        assertEquals(Integer.valueOf(3), exhausted.getRetryCount(), "转人工后重试次数不再增长");
        assertEquals(0, gateway.storeLog.size(), "广播前失败不会变成实际广播");
        assertEquals("SIGNED", recordStatus());
        // 此后不再自动处理
        service.now += 3_700_000L;
        assertEquals(0, task.runBatch());
    }

    @Test
    @DisplayName("#126 审查回归：观察者落库失败不广播但占用一次预算；达到上限转人工不再发送")
    void observerFailureNeverBroadcastsAndConsumesRetryBudget() throws Exception {
        gateway.throwOnObserver = true;
        setRow("pending_tx_hash=?, first_sent_at=?, next_retry_at=?, retry_count=2", TX_PENDING, new Timestamp(service.now - 120_000L), new Timestamp(service.now - 1_000L));
        // 第 3 次（也是最后一次）自动重试尝试：预签名成功但观察者落库失败 → 契约保证不广播
        task.runBatch();
        MedicalRecordEvidence failedObserve = row();
        assertEquals("PENDING", failedObserve.getStatus());
        assertEquals(0, gateway.storeLog.size(), "观察者失败时网关不广播");
        assertEquals(TX_PENDING, failedObserve.getPendingTxHash(), "观察者未成功落库时旧 pending 哈希保留");
        assertEquals(Boolean.TRUE, failedObserve.getRetryable());
        assertEquals("CHAIN_WRITE_FAILED", failedObserve.getFailCode());
        assertEquals(Integer.valueOf(3), failedObserve.getRetryCount(), "观察者阶段失败也计入本次尝试，避免无限重试");
        // 若观察者落库异常（非并发冲突）后继续：到期后达到上限 → MAX_RETRY_EXCEEDED，不再广播
        gateway.throwOnObserver = false;
        gateway.hideReceipt = true;
        gateway.throwTimeoutAfterStore = true;
        service.now = failedObserve.getNextRetryAt().getTime();
        task.runBatch();
        MedicalRecordEvidence after = row();
        assertEquals("FAILED", after.getStatus());
        assertEquals("MAX_RETRY_EXCEEDED", after.getFailCode());
        assertEquals(Boolean.FALSE, after.getRetryable());
        assertEquals(0, gateway.storeLog.size(), "达到上限后绝不再广播");
        assertEquals("SIGNED", recordStatus());
    }

    @Test
    @DisplayName("#126 审查回归：重试阶段回执 revert → FAILED retryable=false 不再自动重试")
    void retryPhaseRevertBecomesPermanentFailure() throws Exception {
        gateway.revertOnStore = true;
        setRow("pending_tx_hash=?, first_sent_at=?, next_retry_at=?, retry_count=0", TX_PENDING, new Timestamp(service.now - 120_000L), new Timestamp(service.now - 1_000L));
        assertEquals(1, task.runBatch());
        MedicalRecordEvidence after = row();
        assertEquals("FAILED", after.getStatus());
        assertEquals("RECEIPT_REVERT", after.getFailCode());
        assertEquals(Boolean.FALSE, after.getRetryable());
        assertNull(after.getPendingTxHash());
        assertEquals(1, gateway.storeLog.size(), "回滚后绝不重发第二次");
        service.now += 3_700_000L;
        assertEquals(0, task.runBatch());
        assertEquals(1, gateway.storeLog.size());
        assertEquals("SIGNED", recordStatus());
    }

    @Test
    @DisplayName("#126 多实例并发：同一批次只有一个执行者")
    void multipleInstancesOnlyOneRunsSameBatch() throws Exception {
        final int n = 6;
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(n);
        List<Future<Integer>> fs = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            EvidenceReconciliationTask instance = new EvidenceReconciliationTask();
            setField(instance, "evidenceMapper", evidenceMapper); setField(instance, "evidenceService", service); setField(instance, "evidenceWriteLock", lock);
            setField(instance, "enabled", true); setField(instance, "batchSize", 50); setField(instance, "batchLockTtlMillis", 240000L);
            fs.add(pool.submit(() -> { go.await(5, TimeUnit.SECONDS); int rv = instance.runBatch(); System.err.println("LOCK_RESULT=" + rv + " holdersLeft=" + lock.holders.keySet()); return rv; }));
        }
        go.countDown();
        // 种子行已到重试期：只有一个批次锁赢家进入并对账；其余实例必须 0（不重复发/确认）
        int total = 0;
        for (Future<Integer> f : fs) total += f.get(10, TimeUnit.SECONDS);
        pool.shutdown();
        assertEquals(1, total, "6 个实例并发只有 1 个抢到批次锁并推进该行");
        // 6 个实例都尝试抢锁，但 batch 锁只应留下一个成功获取者；用一个会记录持有的锁验证互斥有效
        assertTrue(lock.holders.isEmpty(), "释放后批次锁不残留");
        assertTrue(lock.acquireAttempts.get() >= n && lock.acquireAttempts.get() <= n + 1, "每个实例至多一次批次锁尝试，赢家可再加一次行锁: " + lock.acquireAttempts.get());
        // 再验证：持有批次锁时其他实例直接跳过
        setRow("status='PENDING', tx_hash=NULL, block_number=NULL, contract_address=?, evidence_time=NULL, pending_tx_hash=?, retry_count=0, first_sent_at=?, next_retry_at=?, retryable=1, fail_code=NULL, fail_reason=NULL",
                CONTRACT, TX_PENDING, new Timestamp(service.now), new Timestamp(service.now));
        lock.holders.put(EvidenceReconciliationTask.BATCH_LOCK_KEY, "other-instance");
        gateway.receipts.put(TX_PENDING, receipt("0x0"));
        assertEquals(0, task.runBatch(), "批次锁被其他实例持有时本轮不执行");
        assertEquals("PENDING", row().getStatus());
        assertNull(row().getTxHash(), "其他实例不能推进");
        lock.holders.remove(EvidenceReconciliationTask.BATCH_LOCK_KEY);
    }

    private ChainTransactionReceipt receipt(String status) {
        ChainTransactionReceipt r = new ChainTransactionReceipt();
        r.setTxHash(TX_PENDING); r.setStatus(status); r.setTo(CONTRACT); r.setBlockNumber("33"); return r;
    }

    @Test
    @DisplayName("#126 失败尝试不清空旧的已确认 tx_hash：SQL 守卫保住已确认真实回执，seed 占位与非确认行可清")
    void failedAttemptNeverClearsConfirmedTxHash() throws Exception {
        MedicalRecordEvidence original = row();
        original.setStatus("EVIDENCED"); original.setTxHash(TX_CONFIRMED); original.setBlockNumber("77");
        original.setContractAddress(CONTRACT); original.setEvidenceTime(1_800_000_000L); original.setFailCode(null); original.setFailReason(null);
        original.setExpectedStatus("PENDING");
        assertEquals(1, evidenceMapper.updateEvidence(original));
        // 一次失败尝试/重签/对账清理：内存对象把回执四字段置 null，并把状态写为 FAILED
        original.setStatus("FAILED"); original.setTxHash(null); original.setBlockNumber(null); original.setContractAddress(null); original.setEvidenceTime(null);
        original.setFailCode("RECEIPT_REVERT"); original.setFailReason("revert"); original.setRetryable(Boolean.FALSE); original.setExpectedStatus(null);
        assertEquals(1, evidenceMapper.updateEvidence(original));
        MedicalRecordEvidence kept = row();
        assertEquals(TX_CONFIRMED, kept.getTxHash(), "已确认 tx_hash 永不被失败尝试清空");
        assertEquals("77", kept.getBlockNumber());
        assertEquals(CONTRACT, kept.getContractAddress());
        assertEquals(1_800_000_000L, kept.getEvidenceTime());
        assertEquals("FAILED", kept.getStatus());
        // seed 占位行可被清空
        setRow("status='EVIDENCED', tx_hash='demo-local-seed-not-onchain', contract_address='demo-local-seed', block_number='0'");
        MedicalRecordEvidence seed = row(); seed.setStatus("PENDING"); seed.setTxHash(null); seed.setBlockNumber(null); seed.setContractAddress(null); seed.setEvidenceTime(null);
        assertEquals(1, evidenceMapper.updateEvidence(seed));
        assertNull(row().getTxHash(), "seed 占位 marker 不是真实回执，可清空");
    }

    @Test
    @DisplayName("#126 无 pending_tx_hash 时事件回扫定位交易再查回执→回读确认；回读不一致保持 PENDING 不确认")
    void eventScanFallbackLocatesTxWhenNoPendingHash() throws Exception {
        pendingViaTrackedWrite();
        String tx = gateway.receipts.keySet().iterator().next();
        setRow("pending_tx_hash=NULL, first_sent_at=?, next_retry_at=?", new Timestamp(service.now), new Timestamp(service.now + 60_000L));
        gateway.eventScannedTxHash = tx;
        service.now += 61_000L;
        assertEquals(1, task.runBatch(), "无哈希也能靠事件回扫确认");
        MedicalRecordEvidence done = row();
        assertEquals("EVIDENCED", done.getStatus());
        assertEquals(tx, done.getTxHash());
        assertEquals(1, gateway.storeLog.size(), "事件回扫确认不新发交易");
    }

    @Test
    @DisplayName("#126 回执成功但链上回读与本地不一致：保持 PENDING 不确认也不重发")
    void readbackMismatchKeepsPending() throws Exception {
        pendingViaTrackedWrite();
        String tx = gateway.receipts.keySet().iterator().next();
        gateway.stored.replaceAll((k, v) -> { EvidenceOnChainReceipt c = gateway.copy(v); c.setContentHash("tampered"); return c; });
        setRow("pending_tx_hash=?, first_sent_at=?, next_retry_at=?", tx, new Timestamp(service.now), new Timestamp(service.now + 60_000L));
        assertEquals(0, task.runBatch());
        MedicalRecordEvidence still = row();
        assertEquals("PENDING", still.getStatus());
        assertNull(still.getTxHash());
        assertEquals(1, gateway.storeLog.size());
        assertEquals("SIGNED", recordStatus());
    }

    @Test
    @DisplayName("#118 对账查回执必须带证据群组且支持 0x00 成功状态码")
    void reconcileQueriesReceiptWithRowGroupAndAcceptsHexZero00() throws Exception {
        pendingViaTrackedWrite();
        setRow("group_id=2");
        MedicalRecordEvidence p = row();
        ChainTransactionReceipt r = receipt("0x00");
        r.setTxHash(p.getPendingTxHash());
        gateway.receipts.put(p.getPendingTxHash(), r);

        assertEquals(1, task.runBatch(), "0x00 回执应确认为 EVIDENCED");
        assertEquals(Integer.valueOf(2), gateway.lastReceiptGroup, "查回执必须使用证据所在群组而非默认/空群组");
        assertEquals("EVIDENCED", row().getStatus());
    }

    @Test
    @DisplayName("#118 对账成功回执缺少 to 合约地址时不得凭链上旧记录放宽确认")
    void reconcileNeverConfirmsReceiptWithoutToAddress() throws Exception {
        pendingViaTrackedWrite();
        MedicalRecordEvidence p = row();
        ChainTransactionReceipt r = receipt("0x0");
        r.setTxHash(p.getPendingTxHash());
        r.setTo(null);
        gateway.receipts.put(p.getPendingTxHash(), r);

        assertEquals(0, task.runBatch());
        assertEquals("PENDING", row().getStatus(), "回执缺 to 不得确认 EVIDENCED");
        assertNull(row().getTxHash());
    }

    @Test
    @DisplayName("#118 对账发现链上数据冲突 CHAIN_STATE_CONFLICT 标永久失败且绝不自动重发")
    void reconcileChainStateConflictIsPermanentAndNeverResends() throws Exception {
        pendingViaTrackedWrite();
        gateway.corruptStoredOnWrite = true;
        gateway.stored.clear();
        gateway.receipts.clear();
        gateway.storeLog.clear();
        setRow("status='PENDING', tx_hash=NULL, block_number=NULL, pending_tx_hash=NULL, first_sent_at=?, next_retry_at=?, retry_count=0",
                new Timestamp(service.now - 120_000L), new Timestamp(service.now - 1_000L));
        task.runBatch();
        MedicalRecordEvidence after = row();
        assertEquals(MedicalRecordEvidence.STATUS_FAILED, after.getStatus(), "链上冲突不得保持 PENDING 自动重试: " + after.getFailCode());
        assertEquals("CHAIN_STATE_CONFLICT", after.getFailCode());
        assertEquals(Boolean.FALSE, after.getRetryable());
        assertEquals(1, gateway.storeLog.size(), "冲突后必须立即转人工，不得再次广播");
        service.now += 3_600_000L;
        task.runBatch();
        assertEquals(1, gateway.storeLog.size(), "下一轮对账也不得自动重试已判冲突的行");
    }

    @Test
    @DisplayName("#118 重发后交易哈希与预期不符 TX_HASH_MISMATCH 在对账阶段标永久失败而非继续自动重发")
    void reconcileTxHashMismatchAfterResendIsNotRetriedAgain() throws Exception {
        pendingViaTrackedWrite();
        // 构造无 pending_tx_hash 且已过宽限期的 PENDING 行，走重发分支
        gateway.receipts.clear(); gateway.stored.clear();
        setRow("pending_tx_hash=?, tx_hash=NULL, first_sent_at=?, next_retry_at=?, retry_count=0, retryable=1", TX_PENDING,
                new Timestamp(service.now - 120_000L), new Timestamp(service.now - 1_000L));
        gateway.skipTrackingObserver = true;
        gateway.hideReceipt = true;

        assertEquals(1, task.runBatch());
        MedicalRecordEvidence failed = row();
        assertEquals("FAILED", failed.getStatus(), "对账重发分叉不得继续 PENDING 重试");
        assertEquals("TX_HASH_MISMATCH", failed.getFailCode());
        assertFalse(failed.getRetryable());
        int storeCount = gateway.storeLog.size();
        service.now += 3_600_000L;
        task.runBatch();
        assertEquals(storeCount, gateway.storeLog.size());
    }

    @Test
    @DisplayName("#118 对账成功审计写入病历归属医生 doctor_sys_user_id，使其在本人审计可见")
    void reconcileAuditCarriesDoctorSysUserIdForDoctorVisibility() throws Exception {
        pendingViaTrackedWrite();
        assertEquals(1, task.runBatch());
        assertEquals("EVIDENCED", row().getStatus());
        Integer cnt = jdbc.queryForObject(
                "select count(*) from medical_audit_log where operation='EVIDENCE' and resource='record:126' and result='SUCCESS' and actor_sys_user_id=12",
                Integer.class);
        assertEquals(Integer.valueOf(1), cnt, "存证对账成功审计应归属病历医生 sys_user_id=12");
    }

    @Test
    @DisplayName("#118 定时对账行锁键 group 缺省值与存证服务 defaultGroupId 一致")
    void reconcileRowLockUsesDefaultGroupConsistentWithService() throws Exception {
        inject("evidenceDefaultGroupId", 5);
        setRow("group_id=NULL, pending_tx_hash=?, first_sent_at=?, next_retry_at=?",
                TX_PENDING, new Timestamp(service.now), new Timestamp(service.now + 60_000L));
        task.runBatch();
        assertTrue(lock.lastKey != null && lock.lastKey.startsWith("meditrust:evidence:lock:g5:r126:"),
                "行锁 group 应与存证服务 defaultGroupId=5 一致，实际=" + lock.lastKey);
    }

    @Test
    @DisplayName("#118 SIGN 写库中途失败返回 400 而非 UnexpectedRollbackException，失败审计独立提交保留")
    void signMidWriteFailureReturns400AndPersistsIndependentFailureAudit() throws Exception {
        MedicalRecord r = new MedicalRecord();
        r.setId(126L);
        r.setDoctorSysUserId(12L);
        r.setDoctorId(2L);
        r.setPatientSysUserId(11L);
        r.setVersionNo(1);
        r.setStatus(MedicalRecord.STATUS_COMPLETED);
        r.setPatientName("张三");
        r.setCurrentMedicalHistory("咳嗽");
        when(recordMapper.selectMedicalRecordById(126L)).thenReturn(r);

        com.ruoyi.system.domain.MedicalActor actor = new com.ruoyi.system.domain.MedicalActor();
        actor.setMedicalRole("doctor");
        actor.setSysUserId(12L);
        actor.setInfoId(2L);
        actor.setRealName("王医生");
        when(actorResolver.current()).thenReturn(actor);

        com.ruoyi.system.domain.MedicalRecordVersion mv = new com.ruoyi.system.domain.MedicalRecordVersion();
        mv.setRecordId(126L);
        mv.setVersionNo(1);
        mv.setCanonicalVersion(1);
        when(versionMapper.selectByRecordAndVersion(126L, 1)).thenReturn(mv);

        DoctorSignatureService.KeyMaterial km = signatures.generateKeyMaterial(MASTER_KEY);
        com.ruoyi.system.domain.MedicalUserProfile prof = new com.ruoyi.system.domain.MedicalUserProfile();
        prof.setSignPrivKeyCipher(km.getPrivateKeyCipher());
        prof.setSignPubKey(km.getPublicKeyBase64());
        when(profileMapper.selectByInfoId(any())).thenReturn(prof);
        when(versionMapper.updateSnapshot(anyLong(), anyInt(), anyString())).thenReturn(1);
        // 第二步入库写失败：模拟主事务内已发生写后失败，必须回滚且不冒泡 UnexpectedRollbackException
        when(versionMapper.updateSignerPubKey(anyLong(), anyInt(), anyString())).thenReturn(0);

        com.alibaba.fastjson2.JSONObject res = org.junit.jupiter.api.Assertions.assertDoesNotThrow(
                () -> service.signRecord(126L), "signRecord 失败不得抛出 UnexpectedRollbackException");
        assertEquals(Integer.valueOf(400), res.getInteger("code"), "业务失败应返回 400: " + res.toJSONString());

        Integer failAudit = jdbc.queryForObject(
                "select count(*) from medical_audit_log where operation='SIGN' and result='FAILURE' and actor_sys_user_id=12",
                Integer.class);
        assertTrue(failAudit != null && failAudit >= 1, "业务回滚后 SIGN 失败审计必须独立保留");
    }

    /** 仅测试夹具：包装 DataSource，把连接 prepare 的 SQL 中的 MySQL sysdate() 字面量改写为 H2 支持的 NOW()。 */
    static final class SysdateDataSource implements javax.sql.DataSource {
        private final javax.sql.DataSource d;
        SysdateDataSource(javax.sql.DataSource d) { this.d = d; }
        public java.sql.Connection getConnection() throws java.sql.SQLException { return wrap(d.getConnection()); }
        public java.sql.Connection getConnection(String u, String p) throws java.sql.SQLException { return wrap(d.getConnection(u, p)); }
        private static java.sql.Connection wrap(final java.sql.Connection dc) {
            return (java.sql.Connection) java.lang.reflect.Proxy.newProxyInstance(Issue126ReconcileSqlTest.class.getClassLoader(), new Class<?>[]{java.sql.Connection.class}, (proxy, m, a) -> {
                if (a != null && a.length > 0 && a[0] instanceof String && (m.getName().startsWith("prepare") || m.getName().equals("nativeSQL"))) {
                    Object[] cp = a.clone();
                    cp[0] = ((String) a[0]).replaceAll("(?i)\\bsysdate\\s*\\(\\s*\\)", "NOW()");
                    a = cp;
                } else if (m.getName().equals("createStatement")) {
                    try {
                        Object st = m.invoke(dc, a);
                        return java.lang.reflect.Proxy.newProxyInstance(Issue126ReconcileSqlTest.class.getClassLoader(), new Class<?>[]{java.sql.Statement.class}, (sp, sm, sa) -> {
                            if (sa != null && sa.length > 0 && sa[0] instanceof String && !sa[0].toString().startsWith("CREATE ALIAS")) { Object[] cp = sa.clone(); cp[0] = ((String) sa[0]).replaceAll("(?i)\\bsysdate\\s*\\(\\s*\\)", "NOW()"); sa = cp; }
                            try { Object r = sm.invoke(st, sa); return r == st ? sp : r; } catch (java.lang.reflect.InvocationTargetException e) { throw e.getCause(); }
                        });
                    } catch (java.lang.reflect.InvocationTargetException e) { throw e.getCause(); }
                }
                try { Object r = m.invoke(dc, a); return r == dc ? proxy : r; } catch (java.lang.reflect.InvocationTargetException e) { throw e.getCause(); }
            });
        }
        public java.io.PrintWriter getLogWriter() throws java.sql.SQLException { return d.getLogWriter(); }
        public void setLogWriter(java.io.PrintWriter a) throws java.sql.SQLException { d.setLogWriter(a); }
        public void setLoginTimeout(int a) throws java.sql.SQLException { d.setLoginTimeout(a); }
        public int getLoginTimeout() throws java.sql.SQLException { return d.getLoginTimeout(); }
        public java.util.logging.Logger getParentLogger() throws java.sql.SQLFeatureNotSupportedException { return d.getParentLogger(); }
        public <T> T unwrap(Class<T> a) throws java.sql.SQLException { return d.unwrap(a); }
        public boolean isWrapperFor(Class<?> a) throws java.sql.SQLException { return d.isWrapperFor(a); }
    }
}