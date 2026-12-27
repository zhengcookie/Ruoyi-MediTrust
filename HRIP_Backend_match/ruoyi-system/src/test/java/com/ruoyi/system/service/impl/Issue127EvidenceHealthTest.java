package com.ruoyi.system.service.impl;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import com.ruoyi.system.contract.MedicalEvidence;
import com.ruoyi.system.domain.MedicalActor;
import com.ruoyi.system.domain.MedicalRecord;
import com.ruoyi.system.domain.MedicalRecordEvidence;
import com.ruoyi.system.domain.MedicalRecordVersion;
import com.ruoyi.system.mapper.MedicalRecordEvidenceMapper;
import com.ruoyi.system.mapper.MedicalRecordMapper;
import com.ruoyi.system.mapper.MedicalRecordVersionMapper;
import com.ruoyi.system.service.DoctorSignatureService;
import com.ruoyi.system.service.MedicalActorResolver;
import com.ruoyi.system.service.MedicalAuditService;
import com.ruoyi.system.service.MedicalRecordCanonicalizer;
import com.ruoyi.system.service.MedicalRecordHasher;
import com.ruoyi.system.service.blockchain.BlockchainEvidenceGateway;
import com.ruoyi.system.service.blockchain.ChainTransactionReceipt;
import com.ruoyi.system.service.blockchain.EvidenceHealthCheckService;
import com.ruoyi.system.service.blockchain.EvidenceOnChainReceipt;
import com.ruoyi.system.service.blockchain.EvidenceReceiptProjection;
import com.ruoyi.system.service.blockchain.EvidenceStoreCommand;
import com.ruoyi.system.service.blockchain.StrictEvidenceVerifier;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.fisco.bcos.sdk.abi.FunctionEncoder;
import org.fisco.bcos.sdk.abi.datatypes.Address;
import org.fisco.bcos.sdk.abi.datatypes.Function;
import org.fisco.bcos.sdk.abi.datatypes.Type;
import org.fisco.bcos.sdk.abi.datatypes.Utf8String;
import org.fisco.bcos.sdk.abi.datatypes.generated.Bytes32;
import org.fisco.bcos.sdk.abi.datatypes.generated.Uint256;
import org.fisco.bcos.sdk.client.Client;
import org.fisco.bcos.sdk.client.protocol.response.BcosBlock;
import org.fisco.bcos.sdk.client.protocol.response.BcosTransactionReceipt;
import org.fisco.bcos.sdk.client.protocol.response.BlockNumber;
import org.fisco.bcos.sdk.crypto.CryptoSuite;
import org.fisco.bcos.sdk.crypto.hash.Keccak256;
import org.fisco.bcos.sdk.model.CryptoType;
import org.fisco.bcos.sdk.model.TransactionReceipt;
import org.fisco.bcos.sdk.utils.Numeric;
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

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * #127 T09：三摞分类、原交易补登（幂等 + 绝不发新交易 + 补登后可验真）、事件回扫 topic 三元组与负缓存规则、
 * 重复版本预检 SQL 与非管理员拒绝（含真实 MyBatis XML + H2 行）。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class Issue127EvidenceHealthTest {

    private static final String V1_ADDRESS = "0x1111111111111111111111111111111111111111";
    private static final String V2_ADDRESS = "0x2222222222222222222222222222222222222222";
    private static final String MASTER_KEY = "0123456789abcdef0123456789abcdef";
    private static final String ORIGINAL_TX = "0x" + "a".repeat(64);

    @Mock private MedicalRecordMapper recordMapper;
    @Mock private MedicalRecordVersionMapper versionMapper;
    @Mock private MedicalActorResolver actorResolver;
    @Mock private MedicalAuditService auditService;

    private JdbcTemplate jdbc;
    private SqlSessionFactory sqlSessionFactory;
    private SqlSession session;
    private MedicalRecordEvidenceMapper evidenceMapper;
    private FakeGateway gateway;
    private DoctorSignatureService signatures;
    private EvidenceHealthCheckService service;
    private String masterPriv;
    private String generatedPubKey;

    /** 可控假链：记录所有 store 写入次数，支持按锚定合约存数据与按 tx 存回执。 */
    static class FakeGateway implements BlockchainEvidenceGateway {
        final Map<String, EvidenceOnChainReceipt> chainByContract = new ConcurrentHashMap<>();
        final Map<String, ChainTransactionReceipt> receipts = new ConcurrentHashMap<>();
        final Map<String, EvidenceOnChainReceipt> eventsFound = new ConcurrentHashMap<>();
        final List<String> storeCalls = new ArrayList<>();
        volatile boolean chainUnavailable = false;
        int findCalls = 0;

        String key(Integer group, String addr, Long r, Integer v, String h) {
            return (group == null ? 1 : group) + "|" + addr.toLowerCase() + "|" + r + "|" + v + "|" + h;
        }

        @Override
        public EvidenceOnChainReceipt storeEvidence(EvidenceStoreCommand command) {
            storeCalls.add("legacy");
            throw new AssertionError("禁止在体检/补登中发送链上写交易");
        }

        @Override
        public EvidenceOnChainReceipt storeEvidenceAt(String contractAddress, EvidenceStoreCommand command) {
            storeCalls.add("storeAt:" + contractAddress);
            throw new AssertionError("禁止在体检/补登中发送链上写交易");
        }

        @Override
        public EvidenceOnChainReceipt storeEvidenceAt(Integer groupId, String contractAddress, EvidenceStoreCommand command) {
            storeCalls.add("storeAtGroup:" + contractAddress);
            throw new AssertionError("禁止在体检/补登中发送链上写交易");
        }

        @Override
        public EvidenceOnChainReceipt queryEvidence(Long recordId, Integer versionNo, String contentHash) {
            return queryEvidenceAt(V1_ADDRESS, recordId, versionNo, contentHash);
        }

        @Override
        public EvidenceOnChainReceipt queryEvidenceAt(String contractAddress, Long recordId, Integer versionNo, String contentHash) {
            return queryEvidenceAt(1, contractAddress, recordId, versionNo, contentHash);
        }

        @Override
        public EvidenceOnChainReceipt queryEvidenceAt(Integer groupId, String contractAddress, Long recordId, Integer versionNo, String contentHash) {
            if (chainUnavailable) throw new IllegalStateException("mock chain RPC unreachable");
            EvidenceOnChainReceipt src = chainByContract.get(key(groupId, contractAddress, recordId, versionNo, contentHash));
            EvidenceOnChainReceipt out = new EvidenceOnChainReceipt();
            if (src == null) {
                out.setStatus("NOT_FOUND");
                return out;
            }
            out.setStatus(src.getStatus());
            out.setContentHash(src.getContentHash());
            out.setDoctorSignature(src.getDoctorSignature());
            out.setSignerPubKey(src.getSignerPubKey());
            out.setContractAddress(contractAddress);
            out.setTxHash(src.getTxHash());
            out.setBlockNumber(src.getBlockNumber());
            out.setEvidenceTime(src.getEvidenceTime());
            return out;
        }

        @Override
        public EvidenceOnChainReceipt findEvidenceTransaction(Integer groupId, String contractAddress, Long recordId, Integer versionNo, String contentHash) {
            findCalls++;
            EvidenceOnChainReceipt ev = eventsFound.get(key(groupId, contractAddress, recordId, versionNo, contentHash));
            if (ev == null) return null;
            EvidenceOnChainReceipt out = new EvidenceOnChainReceipt();
            out.setStatus("EVIDENCED");
            out.setTxHash(ev.getTxHash());
            out.setBlockNumber(ev.getBlockNumber());
            out.setContractAddress(contractAddress);
            return out;
        }

        @Override
        public ChainTransactionReceipt queryTransactionReceipt(String txHash) {
            return queryTransactionReceipt(1, txHash);
        }

        @Override
        public ChainTransactionReceipt queryTransactionReceipt(Integer groupId, String txHash) {
            if (chainUnavailable) throw new IllegalStateException("mock chain RPC unreachable");
            return receipts.get(txHash);
        }
    }

    @BeforeEach
    void setUp() throws Exception {
        final String jdbcUrl = "jdbc:h2:mem:issue127_" + System.nanoTime() + ";MODE=MySQL;DB_CLOSE_DELAY=-1";
        JdbcDataSource raw = new JdbcDataSource();
        raw.setURL(jdbcUrl);
        raw.setUser("sa");
        Issue126ReconcileSqlTest.SysdateDataSource ds = new Issue126ReconcileSqlTest.SysdateDataSource(raw);
        jdbc = new JdbcTemplate(ds);
        jdbc.execute("CREATE TABLE medical_record_evidence (id BIGINT AUTO_INCREMENT PRIMARY KEY, record_id BIGINT, version_no INT, content_hash VARCHAR(128), doctor_signature CLOB, signer_pub_key CLOB, tx_hash VARCHAR(128), block_number VARCHAR(64), contract_address VARCHAR(128), evidence_time BIGINT, status VARCHAR(20), fail_reason VARCHAR(500), operator_id BIGINT, anchor_contract_id BIGINT, anchor_contract_address VARCHAR(128), group_id INT, chain_tx_status VARCHAR(32), pending_tx_hash VARCHAR(128), retry_count INT, next_retry_at TIMESTAMP, fail_code VARCHAR(64), first_sent_at TIMESTAMP, retryable TINYINT(1), created_at TIMESTAMP, updated_at TIMESTAMP)");
        SqlSessionFactoryBean fb = new SqlSessionFactoryBean();
        fb.setDataSource(ds);
        fb.setMapperLocations(new PathMatchingResourcePatternResolver().getResources("classpath:mapper/system/MedicalRecordEvidenceMapper.xml"));
        SqlSessionFactory factory = fb.getObject();
        sqlSessionFactory = factory;
        session = factory.openSession(true);
        evidenceMapper = session.getMapper(MedicalRecordEvidenceMapper.class);

        signatures = new DoctorSignatureService();
        DoctorSignatureService.KeyMaterial km = signatures.generateKeyMaterial(MASTER_KEY);
        generatedPubKey = km.getPublicKeyBase64();
        masterPriv = km.getPrivateKeyCipher();
        gateway = new FakeGateway();
        StrictEvidenceVerifier verifier = new StrictEvidenceVerifier(gateway, signatures, new EvidenceReceiptProjection(), 1);
        service = new EvidenceHealthCheckService(evidenceMapper, recordMapper, versionMapper, actorResolver, auditService, gateway, verifier);
        Field f = EvidenceHealthCheckService.class.getDeclaredField("defaultGroupId");
        f.setAccessible(true);
        f.set(service, 1);

        setAdmin();
    }

    private void setAdmin() {
        MedicalActor admin = new MedicalActor();
        admin.setMedicalRole("admin");
        admin.setRealName("管理员");
        admin.setRoleKeys(Collections.singletonList("admin"));
        when(actorResolver.current()).thenReturn(admin);
    }

    @AfterEach
    void tearDown() throws Exception {
        if (session != null) session.close();
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        Field f = target.getClass().getDeclaredField(name);
        f.setAccessible(true);
        f.set(target, value);
    }

    /** 落一份真实签名 + 真实快照哈希的病历，并按场景写入证据表与假链。 */
    private MedicalRecordEvidence seedEvidence(long recordId, int versionNo, String anchorAddress,
                                               String localTxHash, String onChainMode) throws Exception {
        MedicalRecord record = new MedicalRecord();
        record.setId(recordId);
        record.setPatientSysUserId(1000L + recordId);
        record.setDoctorSysUserId(2000L + recordId);
        record.setVersionNo(versionNo);
        record.setStatus(MedicalRecord.STATUS_EVIDENCED);
        record.setPatientName("张三");
        record.setDoctorName("王医生");
        record.setHospitalName("市医院");
        record.setDepartment("内科");
        record.setCurrentMedicalHistory("咳嗽三天");
        record.setPastMedicalHistory("无");
        record.setRegistrationInfo("门诊");

        int canonical = MedicalRecordVersion.CANONICAL_V1;
        String snapshot = MedicalRecordCanonicalizer.canonicalJson(
                MedicalRecordHasher.canonicalFieldsForVersion(record, canonical));
        String hash = MedicalRecordHasher.hashSnapshot(snapshot, canonical);
        String pubKey = pubKeyOf(masterPriv);
        String sig = signatures.sign(hash, masterPriv, MASTER_KEY);
        record.setContentHash(hash);

        MedicalRecordVersion version = new MedicalRecordVersion();
        version.setRecordId(recordId);
        version.setVersionNo(versionNo);
        version.setCanonicalVersion(canonical);
        version.setSnapshot(snapshot);
        version.setContentHash(hash);
        version.setDoctorSignature(sig);
        version.setSignerPubKey(pubKey);

        when(recordMapper.selectMedicalRecordById(recordId)).thenReturn(record);
        when(versionMapper.selectByRecordAndVersion(recordId, versionNo)).thenReturn(version);

        MedicalRecordEvidence ev = new MedicalRecordEvidence();
        ev.setRecordId(recordId);
        ev.setVersionNo(versionNo);
        ev.setContentHash(hash);
        ev.setDoctorSignature(sig);
        ev.setSignerPubKey(pubKey);
        ev.setTxHash(localTxHash);
        ev.setBlockNumber("42");
        ev.setAnchorContractAddress(anchorAddress);
        ev.setContractAddress(anchorAddress);
        ev.setGroupId(1);
        ev.setStatus(MedicalRecordEvidence.STATUS_EVIDENCED);
        evidenceMapper.insertEvidence(ev);

        if (onChainMode != null) {
            EvidenceOnChainReceipt chain = new EvidenceOnChainReceipt();
            chain.setStatus("EVIDENCED");
            chain.setContractAddress(anchorAddress);
            chain.setContentHash(onChainMode.equals("hashMismatch") ? "deadbeef" : hash);
            chain.setDoctorSignature(onChainMode.equals("emptySig") ? "" : onChainMode.equals("sigMismatch") ? "other-sig" : sig);
            chain.setSignerPubKey(onChainMode.equals("pubKeyMismatch") ? "other-pub" : pubKey);
            chain.setTxHash(ORIGINAL_TX);
            chain.setBlockNumber("42");
            chain.setEvidenceTime(1710000000L);
            gateway.chainByContract.put(gateway.key(1, anchorAddress, recordId, versionNo, hash), chain);
        }
        return ev;
    }

    private String pubKeyOf(String privateCipher) throws Exception {
        return generatedPubKey;
    }

    @Test
    @DisplayName("AC1/AC5：三摞互斥分类与分页明细正确，全程零链上写交易；非管理员返回 403 且不查链")
    void threePileClassificationAndPagination() throws Exception {
        MedicalRecordEvidence healthy = seedEvidence(1L, 1, V1_ADDRESS, ORIGINAL_TX, "ok");
        putReceipt(ORIGINAL_TX, V1_ADDRESS, "0x2a");
        MedicalRecordEvidence missing = seedEvidence(2L, 1, V1_ADDRESS, null, "ok");
        MedicalRecordEvidence badTx = seedEvidence(3L, 1, V1_ADDRESS, "not-a-valid-hash", "ok");
        MedicalRecordEvidence emptySig = seedEvidence(4L, 1, V1_ADDRESS, ORIGINAL_TX, "emptySig");
        MedicalRecordEvidence wrongAddr = seedEvidence(5L, 1, V2_ADDRESS, ORIGINAL_TX, "ok");

        JSONObject all = service.checkHealth(null, 1, 50);
        assertEquals(200, all.getIntValue("code"), all.toJSONString());
        JSONObject counts = all.getJSONObject("summary");
        assertEquals(1, counts.getIntValue("HEALTHY"));
        assertEquals(2, counts.getIntValue("MISSING_RECEIPT_ONLY"));
        assertEquals(2, counts.getIntValue("ANCHOR_INVALID"));
        assertEquals(5, counts.getIntValue("totalEvidenced"));
        assertEquals(5, all.getJSONArray("rows").size());
        assertTrue(gateway.storeCalls.isEmpty(), "体检绝不发送任何链上写交易");
        assertEquals(0, gateway.findCalls, "体检不应触发事件回扫");

        // 分页 + 指定类别过滤
        JSONObject page1 = service.checkHealth("MISSING_RECEIPT_ONLY", 1, 1);
        assertEquals(2, page1.getIntValue("total"));
        assertEquals(1, page1.getJSONArray("rows").size());
        assertEquals(missing.getId(), page1.getJSONArray("rows").getJSONObject(0).getLong("evidenceId"));
        assertEquals(2, page1.getJSONObject("summary").getIntValue("MISSING_RECEIPT_ONLY"), "summary 始终给出全局三摞统计");
        JSONObject page2 = service.checkHealth("missing_receipt_only", 2, 1);
        assertEquals(badTx.getId(), page2.getJSONArray("rows").getJSONObject(0).getLong("evidenceId"));

        JSONObject h = service.checkHealth("HEALTHY", 1, 10);
        assertEquals(healthy.getId(), h.getJSONArray("rows").getJSONObject(0).getLong("evidenceId"));
        assertEquals(1, h.getIntValue("total"));
        assertEquals(5, h.getJSONObject("summary").getIntValue("totalEvidenced"));

        // 非管理员拒绝
        MedicalActor doctor = new MedicalActor();
        doctor.setMedicalRole("doctor");
        doctor.setRealName("王医生");
        when(actorResolver.current()).thenReturn(doctor);
        int rowsBefore = jdbc.queryForObject("select count(*) from medical_record_evidence", Integer.class);
        JSONObject denied = service.checkHealth(null, 1, 20);
        assertEquals(403, denied.getIntValue("code"));
        verify(auditService, atLeastOnce()).accessDenied(eq("doctor"), any(), eq("evidence:health:check"));
        assertEquals(403, service.backfillOriginalReceipt(missing.getId(), "try").getIntValue("code"));
        assertEquals(403, service.backfillOriginalReceipt(emptySig.getId(), "try").getIntValue("code"));
        assertEquals(rowsBefore, jdbc.queryForObject("select count(*) from medical_record_evidence", Integer.class).intValue());
        assertTrue(gateway.storeCalls.isEmpty());

        // 控制器注解本身也必须有 admin 权限门禁（源码级契约断言）
        String ctrl = readRepoFile("HRIP_Backend_match/ruoyi-admin/src/main/java/com/ruoyi/web/controller/system/BlockController.java");
        assertPreAuthorizeOnMapping(ctrl, "/admin/evidenceHealth");
        assertPreAuthorizeOnMapping(ctrl, "/admin/evidenceHealth/backfillReceipt");
    }

    @Test
    @DisplayName("AC1/ADR-0005 边界：链上锚定干净但本地回执区块缺失/不符归 MISSING_RECEIPT_ONLY；链不可达单列 CHAIN_UNAVAILABLE 且不判锚定损坏")
    void healthClassificationBoundariesAndChainUnavailable() throws Exception {
        MedicalRecordEvidence blockMismatch = seedEvidence(6L, 1, V1_ADDRESS, ORIGINAL_TX, "ok");
        jdbc.update("update medical_record_evidence set block_number = '999' where id = ?", blockMismatch.getId());
        putReceipt(ORIGINAL_TX, V1_ADDRESS, "0x2a");

        JSONObject beforeUnavailable = service.checkHealth("MISSING_RECEIPT_ONLY", 1, 20);
        assertTrue(beforeUnavailable.getJSONArray("rows").stream().anyMatch(o ->
                ((JSONObject) o).getLongValue("evidenceId") == blockMismatch.getId()),
                "链上锚定干净、仅本地回执字段未通过核验属于可补登摞");

        gateway.chainUnavailable = true;
        JSONObject duringOutage = service.checkHealth(null, 1, 50);
        assertEquals(0, duringOutage.getJSONObject("summary").getIntValue("ANCHOR_INVALID"),
                "链不可达绝不能把健康锚定误判为 ANCHOR_INVALID");
        assertEquals(1, duringOutage.getJSONObject("summary").getIntValue("CHAIN_UNAVAILABLE"));
        assertEquals(503, service.backfillOriginalReceipt(blockMismatch.getId(), "outage").getIntValue("code"));
        assertEquals("999", jdbc.queryForObject("select block_number from medical_record_evidence where id = ?",
                String.class, blockMismatch.getId()));
        gateway.chainUnavailable = false;
    }

    private void putReceipt(String txHash, String toAddr, String blockNumber) {
        ChainTransactionReceipt r = new ChainTransactionReceipt();
        r.setTxHash(txHash);
        r.setStatus("0x0");
        r.setTo(toAddr);
        r.setBlockNumber(blockNumber);
        gateway.receipts.put(txHash, r);
    }

    @Test
    @DisplayName("AC2/AC5：MISSING_RECEIPT_ONLY 补登原 txHash 与 blockNumber，不发新交易，补登后严格验真通过且重复补登幂等")
    void backfillOriginalReceiptRepairsAndIsIdempotent() throws Exception {
        MedicalRecordEvidence ev = seedEvidence(10L, 1, V1_ADDRESS, null, "ok");
        putReceipt(ORIGINAL_TX, V1_ADDRESS, "0x2a");
        EvidenceOnChainReceipt eventHit = new EvidenceOnChainReceipt();
        eventHit.setTxHash(ORIGINAL_TX);
        eventHit.setBlockNumber("0x2a");
        gateway.eventsFound.put(gateway.key(1, V1_ADDRESS, 10L, 1, ev.getContentHash()), eventHit);

        // 补登前本地因缺 txHash 不可信
        MedicalRecordEvidence before = evidenceMapper.selectById(ev.getId());
        assertNull(before.getTxHash());
        assertFalse(gateway.storeCalls.size() > 0);

        JSONObject result = service.backfillOriginalReceipt(ev.getId(), "历史丢回执人工确认");
        assertEquals(200, result.getIntValue("code"), result.toJSONString());
        assertTrue(result.getBooleanValue("repaired"));
        assertEquals(ORIGINAL_TX, result.getString("txHash"));
        assertEquals("42", result.getString("blockNumber"));
        assertTrue(result.getBooleanValue("trusted"), "补登后严格验真 trusted=true：" + result.toJSONString());
        assertTrue(gateway.storeCalls.isEmpty(), "补登绝不发送新交易");

        // 内存库断言：只改回执字段，不动哈希/签名/公钥/状态
        MedicalRecordEvidence after = evidenceMapper.selectById(ev.getId());
        assertEquals(ORIGINAL_TX, after.getTxHash());
        assertEquals("42", after.getBlockNumber());
        assertEquals(before.getContentHash(), after.getContentHash());
        assertEquals(before.getDoctorSignature(), after.getDoctorSignature());
        assertEquals(before.getSignerPubKey(), after.getSignerPubKey());
        assertEquals("EVIDENCED", after.getStatus());

        // 重复补登幂等：第二次走 HEALTHY 幂等分支，不再触发事件回扫、不改库
        int findCallsAfterFirst = gateway.findCalls;
        JSONObject second = service.backfillOriginalReceipt(ev.getId(), "retry");
        assertEquals(200, second.getIntValue("code"), second.toJSONString());
        assertFalse(second.getBooleanValue("repaired"));
        assertTrue(second.getBooleanValue("alreadyFilled"));
        assertEquals(ORIGINAL_TX, second.getString("txHash"));
        assertEquals(findCallsAfterFirst, gateway.findCalls, "已 HEALTHY 的记录不重复事件回扫");
        assertTrue(gateway.storeCalls.isEmpty());

        // ANCHOR_INVALID 记录禁止补登
        MedicalRecordEvidence invalid = seedEvidence(11L, 1, V1_ADDRESS, null, "emptySig");
        JSONObject refused = service.backfillOriginalReceipt(invalid.getId(), "should refuse");
        assertEquals(409, refused.getIntValue("code"));
        assertEquals("ANCHOR_INVALID", refused.getString("category"));
        assertNull(evidenceMapper.selectById(invalid.getId()).getTxHash());
    }

    @Test
    @DisplayName("AC2 保护：假链上回执合约地址与锚定地址不一致时拒绝补登；MyBatis 乐观更新不覆盖并发改写的 tx_hash")
    void backfillGuardsAgainstWrongReceiptAndConcurrentUpdate() throws Exception {
        MedicalRecordEvidence ev = seedEvidence(20L, 1, V1_ADDRESS, null, "ok");
        EvidenceOnChainReceipt eventHit = new EvidenceOnChainReceipt();
        eventHit.setTxHash(ORIGINAL_TX);
        eventHit.setBlockNumber("42");
        gateway.eventsFound.put(gateway.key(1, V1_ADDRESS, 20L, 1, ev.getContentHash()), eventHit);
        // 回执 to 指向别的合约（例如别人调了另一个地址）
        putReceipt(ORIGINAL_TX, V2_ADDRESS, "0x2a");
        JSONObject mismatch = service.backfillOriginalReceipt(ev.getId(), null);
        assertEquals(409, mismatch.getIntValue("code"));
        assertNull(evidenceMapper.selectById(ev.getId()).getTxHash());

        // 并发抢先写入别的有效 txHash：乐观 UPDATE WHERE tx_hash is null 不命中
        String concurrentTx = "0x" + "b".repeat(64);
        jdbc.update("update medical_record_evidence set tx_hash = ? where id = ?", concurrentTx, ev.getId());
        int updated = evidenceMapper.backfillOriginalReceipt(ev.getId(), 1, null, ORIGINAL_TX, "42", V1_ADDRESS);
        assertEquals(0, updated, "乐观条件 UPDATE 不覆盖并发写入");
        assertEquals(concurrentTx, evidenceMapper.selectById(ev.getId()).getTxHash());
    }

    @Test
    @DisplayName("AC3：FISCO 事件回扫核对合约地址 + topic 三元组（recordId/versionNo/evidenceKey）；只缓存命中不缓存未命中")
    void fiscoEventRescanVerifiesTopicsAndNeverNegativeCaches() throws Exception {
        String contractAddr = V1_ADDRESS;
        String otherContract = V2_ADDRESS;
        String contentHash = "abcdef0123456789abcdef0123456789abcdef0123456789abcdef0123456789";
        long recordId = 77L;
        int versionNo = 3;
        String expectedKey = evidenceKeyHex(recordId, versionNo, contentHash);

        Client client = mock(Client.class);
        when(client.getGroupId()).thenReturn(1);
        when(client.getBlockNumber()).thenAnswer(inv -> {
            BlockNumber bn = new BlockNumber();
            bn.setResult("0x64");
            return bn;
        });
        // 区块 100 放一笔交易：前两次查询时日志 topic 不匹配（比如别的版本先查未命中），第三次改成正确三元组后命中
        String[] txInBlock = { null };
        when(client.getBlockByNumber(any(BigInteger.class), anyBoolean())).thenAnswer(inv -> {
            BigInteger n = inv.getArgument(0);
            BcosBlock block = new BcosBlock();
            BcosBlock.Block b = new BcosBlock.Block();
            List<BcosBlock.TransactionResult> txs = new ArrayList<>();
            if (n.longValue() == 100L && txInBlock[0] != null) {
                txs.add(new BcosBlock.TransactionHash(txInBlock[0]));
            }
            b.setTransactions(txs);
            block.setResult(b);
            return block;
        });

        final String goodTx = "0x" + "c".repeat(64);
        final String[] logMode = { "wrongRecordTopic" };
        when(client.getTransactionReceipt(anyString())).thenAnswer(inv -> {
            String tx = inv.getArgument(0);
            BcosTransactionReceipt resp = new BcosTransactionReceipt();
            TransactionReceipt r = new TransactionReceipt();
            r.setTransactionHash(tx);
            r.setStatus("0x0");
            r.setTo(contractAddr);
            r.setBlockNumber("0x64");
            TransactionReceipt.Logs log = new TransactionReceipt.Logs();
            List<String> topics = new ArrayList<>();
            topics.add("0x" + normalizeHex(Keccak256.calculateHash(
                    "EvidenceStored(bytes32,uint256,uint256,string,address)".getBytes(StandardCharsets.UTF_8))));
            topics.add("0x" + expectedKey);
            if ("wrongContract".equals(logMode[0])) {
                log.setAddress(otherContract);
            } else {
                log.setAddress(contractAddr);
            }
            String ridTopic = logMode[0].equals("wrongRecordTopic") ? pad32Hex(recordId + 1) : pad32Hex(recordId);
            topics.add("0x" + ridTopic);
            topics.add("0x" + pad32Hex(versionNo));
            log.setTopics(topics);
            String encodedData = encodeEventData(contentHash);
            log.setData(encodedData);
            r.setLogs(Collections.singletonList(log));
            resp.setResult(r);
            return resp;
        });

        FiscoBlockchainEvidenceGateway gw = new FiscoBlockchainEvidenceGateway();
        setField(gw, "client", client);
        setField(gw, "cryptoKeyPair", mock(org.fisco.bcos.sdk.crypto.keypair.CryptoKeyPair.class));
        setField(gw, "evidenceContractAddress", contractAddr);
        setField(gw, "groupId", 1);
        setField(gw, "txRecoveryMaxBlocks", 10L);

        // 1) 首次扫不到（topic recordId 不符），返回 null
        txInBlock[0] = "0x" + "9".repeat(64);
        EvidenceOnChainReceipt miss1 = gw.findEvidenceTransaction(1, contractAddr, recordId, versionNo, contentHash);
        assertNull(miss1, "topic 三元组 recordId 不匹配的事件不能算命中");
        long blocksScannedAfterMiss1 = org.mockito.Mockito.mockingDetails(client).getInvocations().stream()
                .filter(i -> i.getMethod().getName().equals("getBlockByNumber")).count();
        assertTrue(blocksScannedAfterMiss1 > 0, "未命中必须真实扫过区块而不是跳过回扫");

        // 2) 同一目标第二次查询：把日志改成「别的合约发出的相同 topic」依然不算命中
        logMode[0] = "wrongContract";
        assertNull(gw.findEvidenceTransaction(1, contractAddr, recordId, versionNo, contentHash),
                "非本记录锚定合约地址的事件日志必须忽略");

        // 3) 第三次日志变成完全匹配 -> 必须能查到（未命中没有被负缓存卡死），且触发重新扫链
        logMode[0] = "ok";
        EvidenceOnChainReceipt hit = gw.findEvidenceTransaction(1, contractAddr, recordId, versionNo, contentHash);
        assertNotNull(hit, "未命中不能进缓存，后续落链事件必须能被重复查询发现");
        assertEquals("0x" + "9".repeat(64), hit.getTxHash(), "返回链上日志所属的真实交易哈希");

        // 4) 命中后进缓存：把链上区块清空，第四次查询仍从缓存拿到同一 txHash，不再读 getBlockNumber
        int blockNumberCallsBeforeCacheHit = org.mockito.Mockito.mockingDetails(client).getInvocations().stream()
                .filter(i -> i.getMethod().getName().equals("getBlockNumber")).toArray().length;
        txInBlock[0] = null;
        EvidenceOnChainReceipt cachedHit = gw.findEvidenceTransaction(1, contractAddr, recordId, versionNo, contentHash);
        assertNotNull(cachedHit);
        assertEquals(hit.getTxHash(), cachedHit.getTxHash());
        int blockNumberCallsAfterCacheHit = org.mockito.Mockito.mockingDetails(client).getInvocations().stream()
                .filter(i -> i.getMethod().getName().equals("getBlockNumber")).toArray().length;
        assertEquals(blockNumberCallsBeforeCacheHit, blockNumberCallsAfterCacheHit, "正向命中缓存复用，不再扫链");

        // 5) 不同 groupId / 不同合约地址是不同缓存键，不会串用缓存
        assertNull(gw.findEvidenceTransaction(1, otherContract, recordId, versionNo, contentHash),
                "换锚定合约地址不能命中其他合约的缓存");
    }

    private static String normalizeHex(String s) {
        String v = s.toLowerCase();
        return v.startsWith("0x") ? v.substring(2) : v;
    }

    private static String pad32Hex(long value) {
        return String.format("%064x", value);
    }

    private static String evidenceKeyHex(long recordId, int versionNo, String contentHash) {
        byte[] packed = new byte[64 + contentHash.getBytes(StandardCharsets.UTF_8).length];
        byte[] idB = Numeric.hexStringToByteArray(pad32Hex(recordId));
        byte[] verB = Numeric.hexStringToByteArray(pad32Hex(versionNo));
        System.arraycopy(idB, 0, packed, 0, 32);
        System.arraycopy(verB, 0, packed, 32, 32);
        byte[] hashB = contentHash.getBytes(StandardCharsets.UTF_8);
        System.arraycopy(hashB, 0, packed, 64, hashB.length);
        return normalizeHex(Keccak256.calculateHash(packed));
    }

    private static String encodeEventData(String contentHash) {
        Function fn = new Function("EvidenceStored", Arrays.<Type>asList(
                new Utf8String(contentHash), new Address(V1_ADDRESS)), Collections.emptyList());
        // 事件 data 只有参数 ABI 编码，不含 4 字节函数选择器
        String full = new FunctionEncoder(new CryptoSuite(CryptoType.ECDSA_TYPE)).encode(fn);
        String hex = full.startsWith("0x") ? full.substring(2) : full;
        return hex.substring(8);
    }

    @Test
    @DisplayName("AC4：重复版本预检 SQL 准确列出同一 record_id、version_no 多行的重复组与明细，且不改动数据")
    void duplicateVersionPrecheckSqlListsDuplicates() throws Exception {
        jdbc.execute("DROP TABLE IF EXISTS medical_record_evidence");
        jdbc.execute("CREATE TABLE medical_record_evidence (id BIGINT PRIMARY KEY, record_id BIGINT, version_no INT, content_hash VARCHAR(128), tx_hash VARCHAR(128), block_number VARCHAR(64), contract_address VARCHAR(128), anchor_contract_address VARCHAR(128), group_id INT, status VARCHAR(20), created_at TIMESTAMP, updated_at TIMESTAMP)");
        jdbc.update("insert into medical_record_evidence(id, record_id, version_no, status) values (1, 100, 1, 'EVIDENCED')");
        jdbc.update("insert into medical_record_evidence(id, record_id, version_no, status) values (2, 100, 1, 'EVIDENCED')");
        jdbc.update("insert into medical_record_evidence(id, record_id, version_no, status) values (3, 100, 2, 'EVIDENCED')");
        jdbc.update("insert into medical_record_evidence(id, record_id, version_no, status) values (4, 200, 1, 'FAILED')");
        jdbc.update("insert into medical_record_evidence(id, record_id, version_no, status) values (5, 200, 1, 'EVIDENCED')");
        jdbc.update("insert into medical_record_evidence(id, record_id, version_no, status) values (6, 200, 1, 'PENDING')");

        String sql = readRepoFile("HRIP_Backend_match/sql/precheck_t17_duplicate_evidence.sql");
        String strippedSql = sql.replaceAll("(?m)^\\s*--.*$", "");
        String upper = strippedSql.toUpperCase();
        assertFalse(upper.contains("INSERT ") || upper.contains("UPDATE ") || upper.contains("DELETE ")
                || upper.contains("DROP ") || upper.contains("ALTER ") || upper.contains("CREATE "), "预检脚本只读");

        List<String> statements = new ArrayList<>();
        for (String part : sql.split(";")) {
            String trimmed = part.replaceAll("(?m)^\\s*--.*$", "").trim();
            if (!trimmed.isEmpty() && trimmed.toUpperCase().startsWith("SELECT")) {
                statements.add(trimmed);
            }
        }
        assertEquals(2, statements.size(), "预检脚本含段一汇总与段二明细两条 SELECT");

        try (Connection c = jdbc.getDataSource().getConnection(); Statement st = c.createStatement()) {
            java.sql.ResultSet rs1 = st.executeQuery(statements.get(0));
            List<String> groups = new ArrayList<>();
            while (rs1.next()) {
                groups.add(rs1.getLong("record_id") + ":" + rs1.getInt("version_no") + "=" + rs1.getInt("duplicate_count"));
            }
            assertEquals(Arrays.asList("200:1=3", "100:1=2"), groups);

            java.sql.ResultSet rs2 = st.executeQuery(statements.get(1));
            List<Long> ids = new ArrayList<>();
            while (rs2.next()) ids.add(rs2.getLong("id"));
            assertEquals(Arrays.asList(1L, 2L, 4L, 5L, 6L), ids);
        }
        assertEquals(6, jdbc.queryForObject("select count(*) from medical_record_evidence", Integer.class).intValue());
    }

    @Test
    @DisplayName("AC5 并发幂等：两个管理员同时对同一 MISSING_RECEIPT_ONLY 行补登，只有一个真正写库且结果一致、零新发交易")
    void concurrentBackfillIsIdempotent() throws Exception {
        final MedicalRecordEvidence ev = seedEvidence(30L, 1, V1_ADDRESS, null, "ok");
        putReceipt(ORIGINAL_TX, V1_ADDRESS, "0x2a");
        EvidenceOnChainReceipt eventHit = new EvidenceOnChainReceipt();
        eventHit.setTxHash(ORIGINAL_TX);
        eventHit.setBlockNumber("42");
        gateway.eventsFound.put(gateway.key(1, V1_ADDRESS, 30L, 1, ev.getContentHash()), eventHit);

        // 独立线程内不能复用同一 MyBatis SqlSession（非线程安全）：直接测 SQL 层并发 WHERE 守卫
        // 两个独立线程各自打开真实 MyBatis SqlSession、调用同一个 EvidenceHealthCheckService.backfillOriginalReceipt，
        // 覆盖真实 Mapper XML 的乐观锁 WHERE 守卫与 updated==0 的并发幂等分支（而非另写简化 SQL 自证）。
        final java.util.concurrent.CountDownLatch start = new java.util.concurrent.CountDownLatch(1);
        final java.util.concurrent.CountDownLatch bothClassified = new java.util.concurrent.CountDownLatch(2);
        final java.util.concurrent.atomic.AtomicInteger successWrites = new java.util.concurrent.atomic.AtomicInteger();
        final List<String> errors = Collections.synchronizedList(new ArrayList<String>());
        final List<JSONObject> results = Collections.synchronizedList(new ArrayList<JSONObject>());
        Runnable task = () -> {
            try (SqlSession s = sqlSessionFactory.openSession(true)) {
                MedicalRecordEvidenceMapper mapper = s.getMapper(MedicalRecordEvidenceMapper.class);
                MedicalRecordEvidenceMapper guardedMapper = (MedicalRecordEvidenceMapper) java.lang.reflect.Proxy.newProxyInstance(
                        MedicalRecordEvidenceMapper.class.getClassLoader(),
                        new Class<?>[]{MedicalRecordEvidenceMapper.class},
                        (proxy, method, args) -> {
                            Object out = method.invoke(mapper, args);
                            if ("backfillOriginalReceipt".equals(method.getName())) {
                                bothClassified.countDown();
                                bothClassified.await(3, java.util.concurrent.TimeUnit.SECONDS);
                            }
                            return out;
                        });
                EvidenceHealthCheckService svc = new EvidenceHealthCheckService(guardedMapper, recordMapper, versionMapper,
                        actorResolver, auditService, gateway,
                        new StrictEvidenceVerifier(gateway, signatures, new EvidenceReceiptProjection(), 1));
                start.await(3, java.util.concurrent.TimeUnit.SECONDS);
                JSONObject r = svc.backfillOriginalReceipt(ev.getId(), "并发补登");
                results.add(r);
                if (r.getIntValue("code") == 200 && r.getBooleanValue("repaired")) successWrites.incrementAndGet();
            } catch (Exception e) {
                errors.add(String.valueOf(e));
            }
        };
        Thread t1 = new Thread(task);
        Thread t2 = new Thread(task);
        t1.start();
        t2.start();
        start.countDown();
        t1.join(5000);
        t2.join(5000);
        assertTrue(errors.isEmpty(), "并发补登不应抛错: " + errors);
        assertEquals(2, results.size());
        assertEquals(1, results.stream().filter(r -> r.getBooleanValue("repaired")).count(),
                "两个并发请求中恰好一个 repaired=true（真实 Mapper 乐观锁）: " + results);
        assertEquals(1, results.stream().filter(r -> r.getBooleanValue("alreadyFilled")).count(),
                "另一个并发请求命中 alreadyFilled 幂等分支: " + results);
        assertEquals(1, successWrites.get(), "乐观条件 UPDATE 保证并发只有一个请求写库成功");
        assertEquals(ORIGINAL_TX, evidenceMapper.selectById(ev.getId()).getTxHash());
        assertTrue(gateway.storeCalls.isEmpty());

        // 补登后再体检：该记录进入 HEALTHY 摞
        JSONObject health = service.checkHealth("HEALTHY", 1, 10);
        assertTrue(health.getJSONArray("rows").stream().anyMatch(o ->
                ((JSONObject) o).getLongValue("evidenceId") == ev.getId()));
    }

    private static void assertPreAuthorizeOnMapping(String source, String mapping) {
        int idx = source.indexOf("\"" + mapping + "\"");
        assertTrue(idx > 0, "缺少映射 " + mapping);
        int previousMethodEnd = source.lastIndexOf("public JSONObject", idx - 1);
        String block = source.substring(previousMethodEnd < 0 ? 0 : previousMethodEnd, idx + mapping.length() + 120);
        assertTrue(block.contains("@PreAuthorize(\"@ss.hasRole('admin')\")"), mapping + " 必须有 admin PreAuthorize：" + block);
    }

    private static String readRepoFile(String relative) throws Exception {
        Path dir = Paths.get(System.getProperty("user.dir")).toAbsolutePath();
        for (int i = 0; i < 6 && dir != null; i++, dir = dir.getParent()) {
            Path p = dir.resolve(relative);
            if (Files.exists(p)) return new String(Files.readAllBytes(p), StandardCharsets.UTF_8);
        }
        throw new IllegalStateException("找不到文件 " + relative);
    }
}
