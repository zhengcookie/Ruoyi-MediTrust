package com.ruoyi.system.service.blockchain;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import com.ruoyi.system.domain.MedicalActor;
import com.ruoyi.system.domain.MedicalContractRegistry;
import com.ruoyi.system.domain.MedicalRecord;
import com.ruoyi.system.domain.MedicalRecordAnchorHistory;
import com.ruoyi.system.domain.MedicalRecordEvidence;
import com.ruoyi.system.domain.MedicalRecordVersion;
import com.ruoyi.system.mapper.MedicalContractRegistryMapper;
import com.ruoyi.system.mapper.MedicalRecordAnchorHistoryMapper;
import com.ruoyi.system.mapper.MedicalRecordAuthorizationMapper;
import com.ruoyi.system.mapper.MedicalRecordEvidenceMapper;
import com.ruoyi.system.mapper.MedicalRecordMapper;
import com.ruoyi.system.mapper.MedicalRecordVersionMapper;
import com.ruoyi.system.mapper.MedicalUserProfileMapper;
import com.ruoyi.system.service.DoctorSignatureService;
import com.ruoyi.system.service.MedicalActorResolver;
import com.ruoyi.system.service.MedicalAuditService;
import com.ruoyi.system.service.MedicalRecordCanonicalizer;
import com.ruoyi.system.service.MedicalRecordEvidenceService;
import com.ruoyi.system.service.MedicalRecordHasher;
import com.ruoyi.system.service.impl.FakeBlockchainEvidenceGateway;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.h2.jdbcx.JdbcDataSource;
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
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * #130 合约写入目标切换/回滚与 ANCHOR_INVALID 逐条重锚定。
 * 主接缝（#118 预批）：业务服务公开方法 + FakeBlockchainEvidenceGateway，辅以真实 MyBatis XML + H2 SQL 验证。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class Issue130ContractSwitchAndReanchorTest {

    private static final String V1_ADDR = "0x1111111111111111111111111111111111111111";
    private static final String V2_ADDR = "0x2222222222222222222222222222222222222222";
    private static final String MASTER_KEY = "MediTrustDemoMasterKey_2026_32B!";

    @Mock private MedicalRecordMapper recordMapper;
    @Mock private MedicalRecordVersionMapper versionMapper;
    @Mock private MedicalRecordEvidenceMapper evidenceMapper;
    @Mock private MedicalUserProfileMapper profileMapper;
    @Mock private MedicalActorResolver actorResolver;
    @Mock private MedicalAuditService auditService;
    @Mock private MedicalRecordAuthorizationMapper authorizationMapper;
    @Mock private MedicalContractRegistryMapper registryMapper;
    @Mock private MedicalRecordAnchorHistoryMapper historyMapper;

    private CountingFakeGateway gateway;
    private DoctorSignatureService signatureService;
    private StrictEvidenceVerifier strictVerifier;
    private ContractRegistryService registryService;
    private EvidenceReanchorService reanchorService;
    private EvidenceHealthCheckService healthService;
    private MedicalRecordEvidenceService evidenceService;

    private final Map<Long, MedicalRecord> records = new LinkedHashMap<>();
    private final Map<Long, MedicalRecordVersion> versions = new LinkedHashMap<>();
    private final Map<Long, MedicalRecordEvidence> evidenceById = new LinkedHashMap<>();
    private final Map<Long, MedicalContractRegistry> registryTable = new LinkedHashMap<>();
    private final List<MedicalRecordAnchorHistory> historyRows = new ArrayList<>();
    private long nextEvidenceId = 1L;

    static class CountingFakeGateway extends FakeBlockchainEvidenceGateway {
        int storeCalls = 0;
        final List<String> storeAddresses = new ArrayList<>();

        @Override
        public EvidenceOnChainReceipt storeEvidenceAt(String contractAddress, EvidenceStoreCommand command) {
            storeCalls++;
            storeAddresses.add(contractAddress);
            return super.storeEvidenceAt(contractAddress, command);
        }
    }

    @BeforeEach
    void setUp() throws Exception {
        gateway = new CountingFakeGateway();
        signatureService = new DoctorSignatureService();
        EvidenceReceiptProjection projection = new EvidenceReceiptProjection();
        strictVerifier = new StrictEvidenceVerifier(gateway, signatureService, projection, 1);

        registryService = new ContractRegistryService(registryMapper, historyMapper, actorResolver, auditService);
        setField(registryService, "defaultGroupId", 1);
        setField(registryService, "fallbackContractAddress", V1_ADDR);

        healthService = new EvidenceHealthCheckService(evidenceMapper, recordMapper, versionMapper, actorResolver,
                auditService, gateway, strictVerifier);
        setField(healthService, "defaultGroupId", 1);

        reanchorService = new EvidenceReanchorService(evidenceMapper, recordMapper, versionMapper, historyMapper,
                registryService, healthService, actorResolver, auditService, gateway, strictVerifier);

        evidenceService = new MedicalRecordEvidenceService();
        setField(evidenceService, "medicalRecordMapper", recordMapper);
        setField(evidenceService, "versionMapper", versionMapper);
        setField(evidenceService, "evidenceMapper", evidenceMapper);
        setField(evidenceService, "profileMapper", profileMapper);
        setField(evidenceService, "actorResolver", actorResolver);
        setField(evidenceService, "auditService", auditService);
        setField(evidenceService, "authorizationMapper", authorizationMapper);
        setField(evidenceService, "gateway", gateway);
        setField(evidenceService, "receiptProjection", projection);
        setField(evidenceService, "signatureService", signatureService);
        setField(evidenceService, "signMasterKey", MASTER_KEY);
        setField(evidenceService, "contractRegistryService", registryService);
        setField(evidenceService, "strictEvidenceVerifier", strictVerifier);

        registryTable.put(1L, contract(1L, "V1", V1_ADDR, 1, MedicalContractRegistry.ROLE_ACTIVE_WRITE));
        registryTable.put(2L, contract(2L, "V2", V2_ADDR, 1, MedicalContractRegistry.ROLE_PREPARING));

        when(registryMapper.selectById(anyLong())).thenAnswer(inv -> registryTable.get(inv.getArgument(0)));
        when(registryMapper.selectActiveWriteByGroup(anyInt())).thenAnswer(inv -> {
            Integer gid = inv.getArgument(0);
            return registryTable.values().stream()
                    .filter(c -> Objects.equals(c.getGroupId(), gid))
                    .filter(c -> MedicalContractRegistry.ROLE_ACTIVE_WRITE.equals(c.getRole()))
                    .min(Comparator.comparing(MedicalContractRegistry::getId))
                    .orElse(null);
        });
        when(registryMapper.selectAll(any())).thenAnswer(inv -> {
            Integer gid = inv.getArgument(0);
            List<MedicalContractRegistry> out = new ArrayList<>();
            for (MedicalContractRegistry c : registryTable.values()) {
                if (gid == null || Objects.equals(c.getGroupId(), gid)) out.add(c);
            }
            out.sort(Comparator.comparing(MedicalContractRegistry::getId));
            return out;
        });
        when(registryMapper.demoteActiveWrite(anyInt(), any())).thenAnswer(inv -> {
            Integer gid = inv.getArgument(0);
            Long excludeId = inv.getArgument(1);
            int n = 0;
            for (MedicalContractRegistry c : registryTable.values()) {
                if (Objects.equals(c.getGroupId(), gid) && MedicalContractRegistry.ROLE_ACTIVE_WRITE.equals(c.getRole())
                        && (excludeId == null || !Objects.equals(c.getId(), excludeId))) {
                    c.setRole(MedicalContractRegistry.ROLE_READ_ONLY);
                    n++;
                }
            }
            return n;
        });
        when(registryMapper.updateRole(anyLong(), anyString())).thenAnswer(inv -> {
            MedicalContractRegistry c = registryTable.get(inv.getArgument(0));
            if (c == null) return 0;
            c.setRole(inv.getArgument(1));
            return 1;
        });

        when(recordMapper.selectMedicalRecordById(anyLong())).thenAnswer(inv -> records.get(inv.getArgument(0)));
        when(versionMapper.selectByRecordAndVersion(anyLong(), anyInt()))
                .thenAnswer(inv -> versions.get(inv.getArgument(0)));
        when(evidenceMapper.selectById(anyLong())).thenAnswer(inv -> evidenceById.get(inv.getArgument(0)));
        when(evidenceMapper.selectByRecordAndVersion(anyLong(), anyInt())).thenAnswer(inv -> {
            Long rid = inv.getArgument(0);
            Integer vn = inv.getArgument(1);
            for (MedicalRecordEvidence e : evidenceById.values()) {
                if (Objects.equals(e.getRecordId(), rid) && Objects.equals(e.getVersionNo(), vn)) return e;
            }
            return null;
        });
        when(evidenceMapper.selectEvidencedForHealthCheck()).thenAnswer(inv -> {
            List<MedicalRecordEvidence> out = new ArrayList<>();
            for (MedicalRecordEvidence e : evidenceById.values()) {
                if (MedicalRecordEvidence.STATUS_EVIDENCED.equals(e.getStatus())) out.add(e);
            }
            out.sort(Comparator.comparing(MedicalRecordEvidence::getId));
            return out;
        });
        when(evidenceMapper.insertEvidence(any(MedicalRecordEvidence.class))).thenAnswer(inv -> {
            MedicalRecordEvidence e = inv.getArgument(0);
            if (e.getId() == null) e.setId(nextEvidenceId++);
            evidenceById.put(e.getId(), e);
            return 1;
        });
        when(evidenceMapper.updateEvidence(any(MedicalRecordEvidence.class))).thenAnswer(inv -> {
            MedicalRecordEvidence e = inv.getArgument(0);
            if (!evidenceById.containsKey(e.getId())) return 0;
            evidenceById.put(e.getId(), e);
            return 1;
        });
        when(evidenceMapper.reanchorEvidence(any(), any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenAnswer(inv -> {
                    Long id = inv.getArgument(0);
                    Integer expectedVn = inv.getArgument(1);
                    String expectedTx = inv.getArgument(2);
                    MedicalRecordEvidence cur = evidenceById.get(id);
                    if (cur == null || !MedicalRecordEvidence.STATUS_EVIDENCED.equals(cur.getStatus())
                            || !Objects.equals(cur.getVersionNo(), expectedVn)
                            || !Objects.equals(cur.getTxHash(), expectedTx)) {
                        return 0;
                    }
                    cur.setTxHash(inv.getArgument(3));
                    cur.setBlockNumber(inv.getArgument(4));
                    cur.setContractAddress(inv.getArgument(5));
                    cur.setAnchorContractId(inv.getArgument(6));
                    cur.setAnchorContractAddress(inv.getArgument(7));
                    cur.setGroupId(inv.getArgument(8));
                    cur.setEvidenceTime(inv.getArgument(9));
                    cur.setFailReason(null);
                    return 1;
                });
        when(historyMapper.selectByRecordAndVersion(anyLong(), anyInt())).thenAnswer(inv -> {
            Long rid = inv.getArgument(0);
            Integer vn = inv.getArgument(1);
            List<MedicalRecordAnchorHistory> out = new ArrayList<>();
            for (MedicalRecordAnchorHistory h : historyRows) {
                if (Objects.equals(h.getRecordId(), rid) && Objects.equals(h.getVersionNo(), vn)) out.add(h);
            }
            return out;
        });
        when(historyMapper.insertHistory(any(MedicalRecordAnchorHistory.class))).thenAnswer(inv -> {
            MedicalRecordAnchorHistory h = inv.getArgument(0);
            if (h.getCreatedAt() == null) h.setCreatedAt(new Date());
            historyRows.add(h);
            return 1;
        });

        asDoctor();
    }

    private static MedicalContractRegistry contract(long id, String version, String address, int groupId, String role) {
        MedicalContractRegistry c = new MedicalContractRegistry();
        c.setId(id);
        c.setContractName("MedicalEvidence");
        c.setContractVersion(version);
        c.setContractAddress(address);
        c.setGroupId(groupId);
        c.setRole(role);
        return c;
    }

    private MedicalActor doctor() {
        MedicalActor d = new MedicalActor();
        d.setMedicalRole("doctor");
        d.setRoleKeys(Collections.singletonList("doctor"));
        d.setSysUserId(7L);
        d.setInfoId(7L);
        d.setRealName("责任医生");
        return d;
    }

    private void asDoctor() {
        when(actorResolver.current()).thenReturn(doctor());
    }

    private void asAdmin() {
        MedicalActor a = new MedicalActor();
        a.setMedicalRole("admin");
        a.setRoleKeys(Collections.singletonList("admin"));
        a.setSysUserId(99L);
        a.setRealName("管理员甲");
        when(actorResolver.current()).thenReturn(a);
    }

    private MedicalRecord createSignedRecord(long recordId) throws Exception {
        MedicalRecord r = new MedicalRecord();
        r.setId(recordId);
        r.setPatientSysUserId(1000L + recordId);
        r.setDoctorSysUserId(7L);
        r.setDoctorId(7L);
        r.setVersionNo(1);
        r.setStatus(MedicalRecord.STATUS_SIGNED);
        r.setPatientName("患者" + recordId);
        r.setDoctorName("王医生");
        r.setHospitalName("市医院");
        r.setDepartment("内科");
        r.setCurrentMedicalHistory("咳嗽");

        int canonical = MedicalRecordVersion.CANONICAL_V1;
        String snapshot = MedicalRecordCanonicalizer.canonicalJson(MedicalRecordHasher.canonicalFieldsForVersion(r, canonical));
        String hash = MedicalRecordHasher.hashSnapshot(snapshot, canonical);
        DoctorSignatureService.KeyMaterial km = signatureService.generateKeyMaterial(MASTER_KEY);
        r.setContentHash(hash);

        MedicalRecordVersion v = new MedicalRecordVersion();
        v.setRecordId(recordId);
        v.setVersionNo(1);
        v.setCanonicalVersion(canonical);
        v.setSnapshot(snapshot);
        v.setContentHash(hash);
        v.setDoctorSignature(signatureService.sign(hash, km.getPrivateKeyCipher(), MASTER_KEY));
        v.setSignerPubKey(km.getPublicKeyBase64());

        records.put(recordId, r);
        versions.put(recordId, v);
        return r;
    }

    private MedicalRecordEvidence evidenceOf(long recordId) {
        for (MedicalRecordEvidence e : evidenceById.values()) {
            if (Objects.equals(e.getRecordId(), recordId)) return e;
        }
        return null;
    }

    private JSONObject healthItem(String category, Long evidenceId) {
        JSONObject res = healthService.checkHealth(category, 1, 100);
        assertEquals(200, res.getIntValue("code"), res.toJSONString());
        JSONArray list = res.getJSONArray("items");
        if (list == null) list = res.getJSONArray("rows");
        if (list == null) return null;
        for (int i = 0; i < list.size(); i++) {
            JSONObject o = list.getJSONObject(i);
            if (evidenceId.equals(o.getLong("evidenceId"))) return o;
        }
        return null;
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        Field f = target.getClass().getDeclaredField(name);
        f.setAccessible(true);
        f.set(target, value);
    }

    @Test
    @DisplayName("AC1: 切到 V2 后新存证写 V2，V1 历史存证仍去 V1 地址验真通过；仅管理员可切换")
    void switchToV2KeepsOldEvidenceVerifyingOnV1() throws Exception {
        createSignedRecord(100L);
        createSignedRecord(101L);

        JSONObject e1 = evidenceService.evidenceRecord(100L);
        assertEquals(200, e1.getIntValue("code"), e1.toJSONString());
        MedicalRecordEvidence evA = evidenceOf(100L);
        assertEquals(V1_ADDR, ContractRegistryService.anchorAddressOf(evA));

        asAdmin();
        JSONObject sw = registryService.switchActiveWrite(2L);
        assertEquals(200, sw.getIntValue("code"), sw.toJSONString());
        assertEquals(MedicalContractRegistry.ROLE_ACTIVE_WRITE, registryTable.get(2L).getRole());
        assertEquals(MedicalContractRegistry.ROLE_READ_ONLY, registryTable.get(1L).getRole());

        asDoctor();
        JSONObject e2 = evidenceService.evidenceRecord(101L);
        assertEquals(200, e2.getIntValue("code"), e2.toJSONString());
        MedicalRecordEvidence evB = evidenceOf(101L);
        assertEquals(V2_ADDR, ContractRegistryService.anchorAddressOf(evB));
        assertEquals("EVIDENCED", gateway.queryEvidenceAt(V2_ADDR, 101L, 1, evB.getContentHash()).getStatus());
        assertEquals("NOT_FOUND", gateway.queryEvidenceAt(V1_ADDR, 101L, 1, evB.getContentHash()).getStatus());

        JSONObject verifyOld = evidenceService.verifyRecord(100L);
        assertEquals(200, verifyOld.getIntValue("code"), verifyOld.toJSONString());
        assertTrue(verifyOld.getBooleanValue("trusted"), "V1 历史证据切换后仍须在 V1 严格验真通过: " + verifyOld);
        assertTrue(evidenceService.verifyRecord(101L).getBooleanValue("trusted"));

        JSONObject denied = registryService.switchActiveWrite(1L);
        assertEquals(403, denied.getIntValue("code"));
        assertEquals(MedicalContractRegistry.ROLE_ACTIVE_WRITE, registryTable.get(2L).getRole());
    }

    @Test
    @DisplayName("AC2: 一键回滚 V1 后新存证写回 V1，已写 V2 的证据仍去 V2 验真通过")
    void rollbackToV1WritesNewToV1AndKeepsV2EvidenceVerifyingOnV2() throws Exception {
        createSignedRecord(101L);
        createSignedRecord(102L);

        asAdmin();
        assertEquals(200, registryService.switchActiveWrite(2L).getIntValue("code"));
        asDoctor();
        assertEquals(200, evidenceService.evidenceRecord(101L).getIntValue("code"));
        MedicalRecordEvidence evV2 = evidenceOf(101L);
        assertEquals(V2_ADDR, ContractRegistryService.anchorAddressOf(evV2));

        asAdmin();
        JSONObject rb = registryService.rollbackToV1();
        assertEquals(200, rb.getIntValue("code"), rb.toJSONString());
        assertEquals(1L, rb.getLongValue("contractId"));
        assertEquals(MedicalContractRegistry.ROLE_ACTIVE_WRITE, registryTable.get(1L).getRole());
        assertEquals(MedicalContractRegistry.ROLE_READ_ONLY, registryTable.get(2L).getRole());

        asDoctor();
        assertEquals(200, evidenceService.evidenceRecord(102L).getIntValue("code"));
        MedicalRecordEvidence evV1New = evidenceOf(102L);
        assertEquals(V1_ADDR, ContractRegistryService.anchorAddressOf(evV1New));

        JSONObject verifyV2 = evidenceService.verifyRecord(101L);
        assertTrue(verifyV2.getBooleanValue("trusted"), "已写 V2 的证据回滚后仍须去 V2 验真通过: " + verifyV2);
        assertTrue(evidenceService.verifyRecord(102L).getBooleanValue("trusted"));

        verify(auditService, atLeastOnce()).adminWrite(eq("admin"), anyString(), eq("CONTRACT_ROLLBACK_V1"), anyString());
    }

    @Test
    @DisplayName("AC4/AC5: 重锚定仅管理员可执行；成功后当前指针指向 V2 新交易、严格验真通过且历史表完整归档 V1 凭据")
    void reanchorMovesInvalidRowToV2AndArchivesV1History() throws Exception {
        createSignedRecord(100L);
        asDoctor();
        assertEquals(200, evidenceService.evidenceRecord(100L).getIntValue("code"));
        MedicalRecordEvidence ev = evidenceOf(100L);
        String oldTx = ev.getTxHash();
        String oldBlock = ev.getBlockNumber();
        String contentHash = ev.getContentHash();
        String localSig = ev.getDoctorSignature();

        // 本地签署事实完好，但原交易回执失败 -> 归入 ANCHOR_INVALID
        ChainTransactionReceipt bad = new ChainTransactionReceipt();
        bad.setTxHash(oldTx);
        bad.setTo(V1_ADDR);
        bad.setStatus("0x1");
        bad.setBlockNumber(oldBlock);
        gateway.putTxReceipt(oldTx, bad);

        asAdmin();
        assertEquals(200, registryService.switchActiveWrite(2L).getIntValue("code"));

        JSONObject beforeRow = healthItem(EvidenceHealthCheckService.CATEGORY_ANCHOR_INVALID, ev.getId());
        assertNotNull(beforeRow, "回执异常行应归入 ANCHOR_INVALID");
        assertEquals(Boolean.TRUE, beforeRow.getBoolean("localFactsClean"));

        MedicalRecordAnchorHistory originalV1Row = historyRows.get(0);
        Long originalOperatorId = originalV1Row.getOperatorId();
        java.util.Date originalCreatedAt = originalV1Row.getCreatedAt();

        JSONObject res = reanchorService.reanchorToCurrentWrite(ev.getId(), "切换 V2 后重锚定修复");
        assertEquals(200, res.getIntValue("code"), res.toJSONString());
        assertTrue(res.getBooleanValue("reanchored"));
        assertTrue(res.getBooleanValue("trusted"), "重锚定后必须返回严格验真通过: " + res);

        MedicalRecordEvidence after = evidenceById.get(ev.getId());
        assertEquals(V2_ADDR, after.getAnchorContractAddress());
        assertEquals(V2_ADDR, after.getContractAddress());
        assertNotEquals(oldTx, after.getTxHash());
        assertNotNull(after.getBlockNumber());
        assertEquals(contentHash, after.getContentHash(), "重锚定不得改动签署哈希");
        assertEquals(localSig, after.getDoctorSignature(), "重锚定不得改动本地医生签名");

        JSONObject strict = strictVerifier.verify(records.get(100L), versions.get(100L), after, 1);
        assertTrue(strict.getBooleanValue("trusted"), "去 V2 严格验真应通过: " + strict);

        boolean foundOldArchive = false;
        boolean foundNewArchive = false;
        for (MedicalRecordAnchorHistory h : historyRows) {
            if (Objects.equals(h.getTxHash(), oldTx) && V1_ADDR.equals(h.getContractAddress()) && "RE_ANCHOR".equals(h.getSource())) {
                foundOldArchive = true;
                assertEquals(originalOperatorId, h.getOperatorId(), "归档旧锚定须保留原 V1 锚定操作人");
                assertEquals(originalCreatedAt, h.getCreatedAt(), "归档旧锚定须保留原 V1 锚定时间");
            }
            if (Objects.equals(h.getTxHash(), after.getTxHash()) && V2_ADDR.equals(h.getContractAddress())) {
                foundNewArchive = true;
                assertEquals(Long.valueOf(99L), h.getOperatorId(), "新 V2 锚定历史记录执行重锚定的管理员");
            }
        }
        assertTrue(foundOldArchive, "历史锚定表须保留原 V1 合约与旧交易哈希");
        assertTrue(foundNewArchive, "历史锚定表须记录新 V2 锚定");
        verify(auditService, atLeastOnce()).adminWrite(eq("admin"), anyString(), eq("EVIDENCE_RE_ANCHOR"), eq(String.valueOf(ev.getId())));

        // 修好后链上回执恢复默认按新交易推导，重新体检该行进入 HEALTHY 或不再处于原 V1 锚定异常
        assertNotNull(healthItem(EvidenceHealthCheckService.CATEGORY_HEALTHY, ev.getId()),
                "重锚定后重新体检应归入 HEALTHY");
    }

    @Test
    @DisplayName("AC3: 本地原始医生签名缺失、冲突或验签失败时拒绝重锚定并提示重签；非管理员 403")
    void reanchorRejectsInvalidLocalSignatureAndNonAdmin() throws Exception {
        createSignedRecord(100L);
        asDoctor();
        assertEquals(200, evidenceService.evidenceRecord(100L).getIntValue("code"));
        MedicalRecordEvidence ev = evidenceOf(100L);
        String oldTx = ev.getTxHash();

        // 非管理员直接调用 -> 403
        JSONObject nonAdmin = reanchorService.reanchorToCurrentWrite(ev.getId(), "try");
        assertEquals(403, nonAdmin.getIntValue("code"));

        asAdmin();
        registryService.switchActiveWrite(2L);

        // 1) 本地签名验签不通过（篡改签名）
        versions.get(100L).setDoctorSignature("corrupted-signature");
        JSONObject r1 = reanchorService.reanchorToCurrentWrite(ev.getId(), "bad sig");
        assertNotEquals(200, r1.getIntValue("code"));
        assertTrue(r1.getBooleanValue("requireResign"), r1.toJSONString());
        assertTrue(r1.getString("msg").contains("重新签署"), r1.getString("msg"));
        assertEquals(oldTx, ev.getTxHash(), "拒绝时不得改动当前锚定指针");

        // 2) 本地原始签名为空
        versions.get(100L).setDoctorSignature(null);
        ev.setDoctorSignature(null);
        JSONObject r2 = reanchorService.reanchorToCurrentWrite(ev.getId(), "missing sig");
        assertNotEquals(200, r2.getIntValue("code"));
        assertTrue(r2.getBooleanValue("requireResign"));
        assertTrue(r2.getString("msg").contains("重新签署"));

        verify(historyMapper, times(1)).insertHistory(any(MedicalRecordAnchorHistory.class)); // 仅首次存证写过的 1 条，拒绝重锚定未新增
        assertTrue(gateway.storeAddresses.stream().noneMatch(V2_ADDR::equalsIgnoreCase),
                "本地签名无效/缺失时绝不向当前写入合约发起硬搬交易");
    }

    @Test
    @DisplayName("重锚定链上写入或回执核验失败、乐观锁并发冲突时不动本地当前指针且不写归档")
    void reanchorFailureLeavesDatabaseUntouched() throws Exception {
        createSignedRecord(100L);
        asDoctor();
        assertEquals(200, evidenceService.evidenceRecord(100L).getIntValue("code"));
        MedicalRecordEvidence ev = evidenceOf(100L);
        String oldTx = ev.getTxHash();

        // 让旧 V1 锚定回执异常进入 ANCHOR_INVALID 分类（仅该旧交易哈希），且不影响后续新 V2 交易的默认回执规则
        ChainTransactionReceipt badOld = new ChainTransactionReceipt();
        badOld.setTxHash(oldTx);
        badOld.setTo(V1_ADDR);
        badOld.setStatus("0x1");
        badOld.setBlockNumber(ev.getBlockNumber());
        gateway.putTxReceipt(oldTx, badOld);

        asAdmin();
        registryService.switchActiveWrite(2L);

        // 交易回执 status 失败（0x1）-> 链上核验不通过，DB 不动
        gateway.setTxReceiptStatus("0x1");
        JSONObject failedTx = reanchorService.reanchorToCurrentWrite(ev.getId(), "receipt failed");
        assertNotEquals(200, failedTx.getIntValue("code"));
        assertEquals(oldTx, ev.getTxHash());

        // 乐观锁并发冲突：模拟 0 行更新
        gateway.setTxReceiptStatus("0x0");
        when(evidenceMapper.reanchorEvidence(any(), any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(0);
        JSONObject conflict = reanchorService.reanchorToCurrentWrite(ev.getId(), "concurrent");
        assertNotEquals(200, conflict.getIntValue("code"));
        assertEquals(oldTx, evidenceById.get(ev.getId()).getTxHash());

        verify(historyMapper, times(1)).insertHistory(any(MedicalRecordAnchorHistory.class)); // 仅首次存证写过的 1 条，拒绝重锚定未新增
    }

    @Test
    @DisplayName("Spec：非 ANCHOR_INVALID 记录（健康或仅缺回执）直接调 API 也拒绝重锚定且不发新交易")
    void reanchorRefusesNonAnchorInvalidRowsEvenIfApiCalledDirectly() throws Exception {
        createSignedRecord(100L);
        asDoctor();
        assertEquals(200, evidenceService.evidenceRecord(100L).getIntValue("code"));
        MedicalRecordEvidence healthyEv = evidenceOf(100L);

        asAdmin();
        registryService.switchActiveWrite(2L);

        JSONObject healthyRes = reanchorService.reanchorToCurrentWrite(healthyEv.getId(), "try healthy");
        assertNotEquals(200, healthyRes.getIntValue("code"), healthyRes.toJSONString());
        assertEquals(EvidenceHealthCheckService.CATEGORY_HEALTHY, healthyRes.getString("category"));
        assertEquals(V1_ADDR, healthyEv.getAnchorContractAddress());
        verify(historyMapper, times(1)).insertHistory(any(MedicalRecordAnchorHistory.class));
        assertTrue(gateway.storeAddresses.stream().noneMatch(V2_ADDR::equalsIgnoreCase),
                "HEALTHY 记录被拒后绝不能向 V2 发起重锚定交易");

        // 再验一行本地签名被污染的记录：归入 ANCHOR_INVALID 但 localFactsClean=false，拒绝且 requireResign=true
        versions.get(100L).setDoctorSignature("tampered");
        JSONObject dirtyRes = reanchorService.reanchorToCurrentWrite(healthyEv.getId(), "dirty local");
        assertNotEquals(200, dirtyRes.getIntValue("code"));
        assertTrue(dirtyRes.getBooleanValue("requireResign"));
        assertNotNull(dirtyRes.getJSONArray("reasonCodes"));
        verify(auditService, atLeastOnce()).recordWrite(eq("admin"), anyString(), eq(99L),
                eq("EVIDENCE_RE_ANCHOR"), eq(String.valueOf(healthyEv.getId())), eq(false));
    }

    @Test
    @DisplayName("#118 重锚定先终验后提交：StrictEvidenceVerifier 终验不通过时本地指针不动、不新增锚定历史且写失败审计")
    void reanchorPreCommitStrictVerificationFailureKeepsOldPointer() throws Exception {
        createSignedRecord(100L);
        asDoctor();
        assertEquals(200, evidenceService.evidenceRecord(100L).getIntValue("code"));
        MedicalRecordEvidence ev = evidenceOf(100L);
        String oldTx = ev.getTxHash();
        ChainTransactionReceipt badOld = new ChainTransactionReceipt();
        badOld.setTxHash(oldTx);
        badOld.setTo(V1_ADDR);
        badOld.setStatus("0x1");
        badOld.setBlockNumber(ev.getBlockNumber());
        gateway.putTxReceipt(oldTx, badOld);
        asAdmin();
        assertEquals(200, registryService.switchActiveWrite(2L).getIntValue("code"));
        int historyBefore = historyRows.size();

        StrictEvidenceVerifier failingVerifier = mock(StrictEvidenceVerifier.class);
        JSONObject untrusted = new JSONObject();
        untrusted.put("trusted", false);
        untrusted.put("verificationStatus", "MISMATCH");
        when(failingVerifier.verify(any(), any(), any(), anyInt())).thenReturn(untrusted);
        EvidenceReanchorService svc = new EvidenceReanchorService(evidenceMapper, recordMapper, versionMapper, historyMapper,
                registryService, healthService, actorResolver, auditService, gateway, failingVerifier);

        JSONObject res = svc.reanchorToCurrentWrite(ev.getId(), "终验不通过回归测试");
        assertNotEquals(200, res.getIntValue("code"), res.toJSONString());
        assertEquals(oldTx, ev.getTxHash(), "终验不通过时本地 tx_hash 必须保持原锚定，绝不先提交再验");
        assertEquals(V1_ADDR, ContractRegistryService.anchorAddressOf(ev));
        assertEquals(historyBefore, historyRows.size(), "终验不通过不得写入新锚定历史");
        assertTrue(gateway.storeAddresses.stream().anyMatch(V2_ADDR::equalsIgnoreCase), "链上 V2 交易已写入供排查");
        verify(auditService, atLeastOnce()).recordWrite(eq("admin"), anyString(), eq(99L), eq("EVIDENCE_RE_ANCHOR"), eq(String.valueOf(ev.getId())), eq(false));
    }

    @Test
    @DisplayName("#118 US7：显式指定历史版本号 verifyRecord(recordId, versionNo) 与体检在升版后仍验证 v1 原合约存证")
    void explicitHistoricalVersionVerifyAndHealthStayTrusted() throws Exception {
        createSignedRecord(100L);
        asDoctor();
        assertEquals(200, evidenceService.evidenceRecord(100L).getIntValue("code"));
        MedicalRecordEvidence ev1 = evidenceOf(100L);
        MedicalRecordVersion v1Version = versions.get(100L);

        MedicalRecord v2 = new MedicalRecord();
        org.springframework.beans.BeanUtils.copyProperties(records.get(100L), v2);
        v2.setVersionNo(2);
        v2.setCurrentMedicalHistory("高热");
        String snap2 = MedicalRecordCanonicalizer.canonicalJson(MedicalRecordHasher.canonicalFieldsForVersion(v2, 1));
        v2.setContentHash(MedicalRecordHasher.hashSnapshot(snap2, 1));
        records.put(100L, v2);
        when(versionMapper.selectByRecordAndVersion(100L, 1)).thenReturn(v1Version);

        asDoctor();
        JSONObject historical = evidenceService.verifyRecord(100L, 1);
        assertEquals(200, historical.getIntValue("code"), historical.toJSONString());
        assertEquals(Integer.valueOf(1), historical.getInteger("versionNo"));
        assertTrue(historical.getBooleanValue("trusted"), historical.toJSONString());

        asAdmin();
        assertNotNull(healthItem(EvidenceHealthCheckService.CATEGORY_HEALTHY, ev1.getId()),
                "病历升版后 v1 存证体检仍应 HEALTHY");
    }

    @Test
    @DisplayName("真实 MyBatis XML + H2：reanchorEvidence 绕过 updateEvidence 不可变守卫、不动签署字段且乐观锁拦截旧期望")
    void h2ReanchorSqlBypassesImmutableGuardAndOptimisticLocks() throws Exception {
        JdbcDataSource raw = new JdbcDataSource();
        raw.setURL("jdbc:h2:mem:issue130reanchor_" + System.nanoTime() + ";MODE=MySQL;DB_CLOSE_DELAY=-1");
        raw.setUser("sa");
        javax.sql.DataSource ds = sysdateRewritingDataSource(raw);
        JdbcTemplate jdbc = new JdbcTemplate(ds);
        jdbc.execute("CREATE TABLE medical_record_evidence (id BIGINT AUTO_INCREMENT PRIMARY KEY, record_id BIGINT, version_no INT, content_hash VARCHAR(128), doctor_signature CLOB, signer_pub_key CLOB, tx_hash VARCHAR(128), block_number VARCHAR(64), contract_address VARCHAR(128), evidence_time BIGINT, status VARCHAR(20), fail_reason VARCHAR(500), operator_id BIGINT, anchor_contract_id BIGINT, anchor_contract_address VARCHAR(128), group_id INT, chain_tx_status VARCHAR(32), pending_tx_hash VARCHAR(128), retry_count INT, next_retry_at TIMESTAMP, fail_code VARCHAR(64), first_sent_at TIMESTAMP, retryable TINYINT(1), created_at TIMESTAMP, updated_at TIMESTAMP)");
        jdbc.execute("CREATE TABLE medical_record_anchor_history (id BIGINT AUTO_INCREMENT PRIMARY KEY, record_id BIGINT, version_no INT, evidence_id BIGINT, anchor_contract_id BIGINT, contract_address VARCHAR(128), group_id INT, tx_hash VARCHAR(128), block_number VARCHAR(64), anchor_status VARCHAR(32), operator_id BIGINT, source VARCHAR(32), created_at TIMESTAMP)");
        jdbc.update("INSERT INTO medical_record_evidence (id, record_id, version_no, content_hash, doctor_signature, signer_pub_key, tx_hash, block_number, contract_address, anchor_contract_address, group_id, status, evidence_time, created_at, updated_at) VALUES (1, 100, 1, 'hash-1', 'sig-1', 'pub-1', ?, '11', ?, ?, 1, 'EVIDENCED', 1700000000, sysdate(), sysdate())", oldTxLiteral(), V1_ADDR, V1_ADDR);

        SqlSessionFactoryBean fb = new SqlSessionFactoryBean();
        fb.setDataSource(ds);
        fb.setMapperLocations(new org.springframework.core.io.Resource[]{
                new PathMatchingResourcePatternResolver().getResource("classpath:mapper/system/MedicalRecordEvidenceMapper.xml"),
                new PathMatchingResourcePatternResolver().getResource("classpath:mapper/system/MedicalRecordAnchorHistoryMapper.xml")
        });
        SqlSessionFactory factory = fb.getObject();

        String newTx = "0x" + "b".repeat(64);
        try (SqlSession s = factory.openSession(true)) {
            MedicalRecordEvidenceMapper em = s.getMapper(MedicalRecordEvidenceMapper.class);
            MedicalRecordAnchorHistoryMapper hm = s.getMapper(MedicalRecordAnchorHistoryMapper.class);

            // 常规 updateEvidence 因 #126 守卫不能覆盖已确认回执
            MedicalRecordEvidence probe = em.selectById(1L);
            probe.setTxHash(newTx);
            probe.setBlockNumber("22");
            probe.setContractAddress(V2_ADDR);
            em.updateEvidence(probe);
            assertEquals(oldTxLiteral(), em.selectById(1L).getTxHash(), "普通 updateEvidence 必须保留原回执守卫");

            // 专用 reanchorEvidence 允许在管理员确认后切换锚定指针，且不动签署事实
            int updated = em.reanchorEvidence(1L, 1, oldTxLiteral(), newTx, "22", V2_ADDR, 2L, V2_ADDR, 1, 1710000001L);
            assertEquals(1, updated);
            MedicalRecordEvidence after = em.selectById(1L);
            assertEquals(newTx, after.getTxHash());
            assertEquals("22", after.getBlockNumber());
            assertEquals(V2_ADDR, after.getContractAddress());
            assertEquals(V2_ADDR, after.getAnchorContractAddress());
            assertEquals("hash-1", after.getContentHash());
            assertEquals("sig-1", after.getDoctorSignature());
            assertEquals("pub-1", after.getSignerPubKey());
            assertEquals(MedicalRecordEvidence.STATUS_EVIDENCED, after.getStatus());

            // 携带过期 expectedTxHash 的并发更新被拒绝
            int stale = em.reanchorEvidence(1L, 1, oldTxLiteral(), "0x" + "c".repeat(64), "33", V1_ADDR, 1L, V1_ADDR, 1, 1710000002L);
            assertEquals(0, stale);
            assertEquals(newTx, em.selectById(1L).getTxHash());

            MedicalRecordAnchorHistory h = new MedicalRecordAnchorHistory();
            h.setRecordId(100L);
            h.setVersionNo(1);
            h.setEvidenceId(1L);
            h.setAnchorContractId(1L);
            h.setContractAddress(V1_ADDR);
            h.setGroupId(1);
            h.setTxHash(oldTxLiteral());
            h.setBlockNumber("11");
            h.setAnchorStatus("SUPERSEDED");
            h.setOperatorId(99L);
            h.setSource("RE_ANCHOR");
            hm.insertHistory(h);
            List<MedicalRecordAnchorHistory> rows = hm.selectByRecordAndVersion(100L, 1);
            assertEquals(1, rows.size());
            assertEquals(V1_ADDR, rows.get(0).getContractAddress());
            assertEquals(oldTxLiteral(), rows.get(0).getTxHash());
            assertNotNull(rows.get(0).getCreatedAt());

            java.util.Date fixedPast = new java.util.Date(1700000000000L);
            MedicalRecordAnchorHistory preserved = new MedicalRecordAnchorHistory();
            preserved.setRecordId(100L);
            preserved.setVersionNo(1);
            preserved.setEvidenceId(1L);
            preserved.setContractAddress(V1_ADDR);
            preserved.setTxHash(oldTxLiteral());
            preserved.setAnchorStatus("SUPERSEDED");
            preserved.setOperatorId(7L);
            preserved.setSource("RE_ANCHOR");
            preserved.setCreatedAt(fixedPast);
            hm.insertHistory(preserved);
            List<MedicalRecordAnchorHistory> all = hm.selectByRecordAndVersion(100L, 1);
            assertEquals(2, all.size());
            assertEquals(fixedPast, all.get(1).getCreatedAt(), "传入 createdAt 时 insertHistory 必须保留原锚定时间");
        }
    }

    /** 仅测试夹具：将生产 XML 中 MySQL sysdate() 字面改写为 H2 支持的 NOW()，其余 SQL 原样执行。 */
    private static javax.sql.DataSource sysdateRewritingDataSource(final javax.sql.DataSource raw) {
        return (javax.sql.DataSource) java.lang.reflect.Proxy.newProxyInstance(
                Issue130ContractSwitchAndReanchorTest.class.getClassLoader(),
                new Class<?>[]{javax.sql.DataSource.class},
                (proxy, method, args) -> {
                    Object result = method.invoke(raw, args);
                    if (result instanceof java.sql.Connection && method.getName().equals("getConnection")) {
                        final java.sql.Connection conn = (java.sql.Connection) result;
                        return java.lang.reflect.Proxy.newProxyInstance(
                                Issue130ContractSwitchAndReanchorTest.class.getClassLoader(),
                                new Class<?>[]{java.sql.Connection.class},
                                (p2, m2, a2) -> {
                                    if (m2.getName().equals("prepareStatement") && a2 != null && a2.length > 0 && a2[0] instanceof String) {
                                        Object[] copy = a2.clone();
                                        copy[0] = ((String) copy[0]).replaceAll("(?i)\\bsysdate\\s*\\(\\s*\\)", "NOW()");
                                        return m2.invoke(conn, copy);
                                    }
                                    return m2.invoke(conn, a2);
                                });
                    }
                    return result;
                });
    }

    private static String oldTxLiteral() {
        return "0x" + "a".repeat(64);
    }
}