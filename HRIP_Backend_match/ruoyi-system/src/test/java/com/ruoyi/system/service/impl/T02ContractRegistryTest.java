package com.ruoyi.system.service.impl;

import com.alibaba.fastjson2.JSONObject;
import com.ruoyi.system.domain.MedicalActor;
import com.ruoyi.system.domain.MedicalContractRegistry;
import com.ruoyi.system.domain.MedicalRecord;
import com.ruoyi.system.domain.MedicalRecordAnchorHistory;
import com.ruoyi.system.domain.MedicalRecordEvidence;
import com.ruoyi.system.domain.MedicalRecordVersion;
import com.ruoyi.system.domain.MedicalUserProfile;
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
import com.ruoyi.system.service.MedicalRecordEvidenceService;
import com.ruoyi.system.service.blockchain.BlockchainEvidenceGateway;
import com.ruoyi.system.service.blockchain.ContractRegistryService;
import com.ruoyi.system.service.blockchain.EvidenceOnChainReceipt;
import com.ruoyi.system.service.blockchain.EvidenceReceiptProjection;
import com.ruoyi.system.service.blockchain.EvidenceStoreCommand;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * T02 / Issue #120：合约登记表、历史锚定留痕、按 ACTIVE_WRITE 写与按证据自身锚定地址读/验真。
 * 主接缝：MedicalRecordEvidenceService 公开方法 + FakeBlockchainEvidenceGateway。
 */
@ExtendWith(MockitoExtension.class)
class T02ContractRegistryTest {

    private static final String V1 = "0x1111111111111111111111111111111111111111";
    private static final String V2 = "0x2222222222222222222222222222222222222222";

    @Mock private MedicalRecordMapper medicalRecordMapper;
    @Mock private MedicalRecordVersionMapper versionMapper;
    @Mock private MedicalRecordEvidenceMapper evidenceMapper;
    @Mock private MedicalUserProfileMapper profileMapper;
    @Mock private MedicalActorResolver actorResolver;
    @Mock private MedicalAuditService auditService;
    @Mock private MedicalRecordAuthorizationMapper authorizationMapper;
    @Mock private MedicalContractRegistryMapper registryMapper;
    @Mock private MedicalRecordAnchorHistoryMapper historyMapper;

    private FakeBlockchainEvidenceGateway gateway;
    private DoctorSignatureService signatureService;
    private ContractRegistryService registryService;
    private MedicalRecordEvidenceService evidenceService;
    private MedicalRecord record;
    private MedicalRecordVersion version;
    private final Map<String, MedicalRecordEvidence> rows = new HashMap<>();

    @BeforeEach
    void setUp() throws Exception {
        gateway = new FakeBlockchainEvidenceGateway();
        signatureService = new DoctorSignatureService();
        registryService = new ContractRegistryService(registryMapper, historyMapper, actorResolver, auditService);
        setField(registryService, "defaultGroupId", 1);
        setField(registryService, "fallbackContractAddress", V1);

        evidenceService = new MedicalRecordEvidenceService();
        setField(evidenceService, "medicalRecordMapper", medicalRecordMapper);
        setField(evidenceService, "versionMapper", versionMapper);
        setField(evidenceService, "evidenceMapper", evidenceMapper);
        setField(evidenceService, "profileMapper", profileMapper);
        setField(evidenceService, "actorResolver", actorResolver);
        setField(evidenceService, "auditService", auditService);
        setField(evidenceService, "authorizationMapper", authorizationMapper);
        setField(evidenceService, "gateway", gateway);
        setField(evidenceService, "receiptProjection", new EvidenceReceiptProjection());
        setField(evidenceService, "signatureService", signatureService);
        setField(evidenceService, "signMasterKey", "MediTrustDemoMasterKey_2026_32B!");
        setField(evidenceService, "contractRegistryService", registryService);

        record = new MedicalRecord();
        record.setId(100L);
        record.setPatientSysUserId(3L);
        record.setDoctorSysUserId(7L);
        record.setDoctorId(7L);
        record.setVersionNo(1);
        record.setStatus(MedicalRecord.STATUS_SIGNED);
        lenient().when(medicalRecordMapper.selectMedicalRecordById(100L)).thenReturn(record);

        version = new MedicalRecordVersion();
        version.setRecordId(100L);
        version.setVersionNo(1);
        lenient().when(versionMapper.selectByRecordAndVersion(100L, 1)).thenReturn(version);
        lenient().when(versionMapper.selectByRecordAndVersion(eq(101L), eq(1))).thenReturn(null);

        lenient().when(evidenceMapper.selectByRecordAndVersion(100L, 1)).thenAnswer(inv -> rows.get("100:1"));
        lenient().doAnswer(inv -> {
            MedicalRecordEvidence e = inv.getArgument(0);
            rows.put(e.getRecordId() + ":" + e.getVersionNo(), e);
            return 1;
        }).when(evidenceMapper).insertEvidence(any(MedicalRecordEvidence.class));
        lenient().doAnswer(inv -> {
            MedicalRecordEvidence e = inv.getArgument(0);
            rows.put(e.getRecordId() + ":" + e.getVersionNo(), e);
            return 1;
        }).when(evidenceMapper).updateEvidence(any(MedicalRecordEvidence.class));

        lenient().when(medicalRecordMapper.selectMedicalRecordById(100L)).thenReturn(record);

        MedicalActor doctor = new MedicalActor();
        doctor.setMedicalRole("doctor");
        doctor.setSysUserId(7L);
        doctor.setInfoId(7L);
        doctor.setRealName("DrTest");
        lenient().when(actorResolver.current()).thenReturn(doctor);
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

    /** #123：用真实医生密钥与真实规范化快照准备已签署版本，避免假签名绕过严格验签。 */
    private void mockSignedReady() throws Exception {
        signVersion(record, version, MedicalRecordVersion.CANONICAL_V1);
        record.setStatus(MedicalRecord.STATUS_SIGNED);
    }

    private void signVersion(MedicalRecord target, MedicalRecordVersion targetVersion, int canonicalVersion) throws Exception {
        target.setVersionNo(1);
        targetVersion.setCanonicalVersion(canonicalVersion);
        java.util.Map<String, Object> fields = com.ruoyi.system.service.MedicalRecordHasher.canonicalFieldsForVersion(target, canonicalVersion);
        String snapshot = com.ruoyi.system.service.MedicalRecordCanonicalizer.canonicalJson(fields);
        String hash = com.ruoyi.system.service.MedicalRecordHasher.hashSnapshot(snapshot, canonicalVersion);
        DoctorSignatureService.KeyMaterial km = signatureService.generateKeyMaterial("MediTrustDemoMasterKey_2026_32B!");
        target.setContentHash(hash);
        targetVersion.setContentHash(hash);
        targetVersion.setSnapshot(snapshot);
        targetVersion.setDoctorSignature(signatureService.sign(hash, km.getPrivateKeyCipher(), "MediTrustDemoMasterKey_2026_32B!"));
        targetVersion.setSignerPubKey(km.getPublicKeyBase64());
    }

    @Test
    @DisplayName("AC4: 新存证写当前 ACTIVE_WRITE 地址；切换 ACTIVE_WRITE 后新证据写 V2、旧证据仍按 V1 锚定地址验真")
    void newEvidenceUsesActiveWriteAndVerifyUsesRowAnchor() throws Exception {
        MedicalContractRegistry v1 = contract(1L, "V1", V1, 1, MedicalContractRegistry.ROLE_ACTIVE_WRITE);
        MedicalContractRegistry v2 = contract(2L, "V2", V2, 1, MedicalContractRegistry.ROLE_PREPARING);
        final MedicalContractRegistry[] active = {v1};
        when(registryMapper.selectActiveWriteByGroup(1)).thenAnswer(inv -> active[0]);

        mockSignedReady();
        JSONObject first = evidenceService.evidenceRecord(100L);
        assertEquals(200, first.getIntValue("code"), "evidence1: " + first);
        MedicalRecordEvidence ev1 = rows.get("100:1");
        assertEquals(V1, ev1.getAnchorContractAddress(), "证据行应记录自己的锚定合约地址");
        assertEquals(Integer.valueOf(1), ev1.getGroupId());
        assertEquals("EVIDENCED", gateway.queryEvidenceAt(V1, 100L, 1, ev1.getContentHash()).getStatus(),
                "新存证应写到 V1 ACTIVE_WRITE 地址");

        // 切到 V2 ACTIVE_WRITE：V1 变 READ_ONLY，新记录写 V2
        v1.setRole(MedicalContractRegistry.ROLE_READ_ONLY);
        v2.setRole(MedicalContractRegistry.ROLE_ACTIVE_WRITE);
        active[0] = v2;

        JSONObject verifyOld = evidenceService.verifyRecord(100L);
        assertEquals(200, verifyOld.getIntValue("code"));
        assertTrue(verifyOld.getBooleanValue("chainReceipt"), "V1 已转 READ_ONLY，存量证据验真仍须去 V1 查询: " + verifyOld);

        // 第二条不同 record 存到 V2；第一条改写到 V2 锚定但链上在 V1 的证据，验真必须读锚定列而不是全局 V2 地址
        MedicalRecordEvidence anchoredOnV2 = new MedicalRecordEvidence();
        anchoredOnV2.setRecordId(100L);
        anchoredOnV2.setVersionNo(1);
        anchoredOnV2.setContentHash(ev1.getContentHash());
        anchoredOnV2.setDoctorSignature(ev1.getDoctorSignature());
        anchoredOnV2.setSignerPubKey(ev1.getSignerPubKey());
        anchoredOnV2.setStatus(MedicalRecordEvidence.STATUS_EVIDENCED);
        anchoredOnV2.setTxHash("0x" + "a".repeat(64));
        anchoredOnV2.setContractAddress(V2);
        anchoredOnV2.setAnchorContractAddress(V1); // 显式锚定列优先于全局/其他列
        rows.put("100:1", anchoredOnV2);
        JSONObject verifyAnchored = evidenceService.verifyRecord(100L);
        assertTrue(verifyAnchored.getBooleanValue("chainReceipt"), "验真必须按证据行自身的锚定合约地址查询: " + verifyAnchored);

        MedicalRecord newRec = new MedicalRecord();
        newRec.setId(101L);
        newRec.setPatientSysUserId(3L);
        newRec.setDoctorSysUserId(7L);
        newRec.setDoctorId(7L);
        newRec.setVersionNo(1);
        newRec.setStatus(MedicalRecord.STATUS_SIGNED);
        when(medicalRecordMapper.selectMedicalRecordById(101L)).thenReturn(newRec);
        MedicalRecordVersion nv = new MedicalRecordVersion();
        nv.setRecordId(101L);
        nv.setVersionNo(1);
        signVersion(newRec, nv, MedicalRecordVersion.CANONICAL_V1);
        lenient().when(versionMapper.selectByRecordAndVersion(eq(101L), eq(1))).thenReturn(nv);
        newRec.setStatus(MedicalRecord.STATUS_SIGNED);
        JSONObject second = evidenceService.evidenceRecord(101L);
        assertEquals(200, second.getIntValue("code"), "evidence2: " + second);
        assertEquals(V2, gateway.queryEvidenceAt(V2, 101L, 1, second.getString("contentHash")).getContractAddress(),
                "切换后新存证应写到 V2 地址");
    }

    @Test
    @DisplayName("AC3: 同群组切换 ACTIVE_WRITE 最多只有一条处于 ACTIVE_WRITE；切换失败不破坏原 ACTIVE_WRITE")
    void switchActiveWriteKeepsAtMostOneActiveWrite() {
        MedicalContractRegistry v1 = contract(1L, "V1", V1, 1, MedicalContractRegistry.ROLE_ACTIVE_WRITE);
        MedicalContractRegistry v2 = contract(2L, "V2", V2, 1, MedicalContractRegistry.ROLE_PREPARING);
        List<MedicalContractRegistry> table = new ArrayList<>(Arrays.asList(v1, v2));
        when(registryMapper.selectById(2L)).thenReturn(v2);
        doAnswer(inv -> {
            int groupId = inv.getArgument(0);
            for (MedicalContractRegistry c : table) {
                if (c.getGroupId() == groupId && MedicalContractRegistry.ROLE_ACTIVE_WRITE.equals(c.getRole())) {
                    c.setRole(MedicalContractRegistry.ROLE_READ_ONLY);
                }
            }
            return 1;
        }).when(registryMapper).demoteActiveWrite(eq(1), any());
        doAnswer(inv -> {
            MedicalContractRegistry c = table.stream().filter(x -> x.getId().equals(inv.getArgument(0))).findFirst().get();
            c.setRole(inv.getArgument(1));
            return 1;
        }).when(registryMapper).updateRole(anyLong(), anyString());

        MedicalActor admin = new MedicalActor();
        admin.setMedicalRole("admin");
        admin.setRoleKeys(Collections.singletonList("admin"));
        admin.setRealName("Admin");
        when(actorResolver.current()).thenReturn(admin);
        JSONObject switched = registryService.switchActiveWrite(2L);
        assertEquals(200, switched.getIntValue("code"), "switch: " + switched);
        assertEquals(MedicalContractRegistry.ROLE_READ_ONLY, v1.getRole());
        assertEquals(MedicalContractRegistry.ROLE_ACTIVE_WRITE, v2.getRole());
        assertEquals(1L, table.stream().filter(c -> MedicalContractRegistry.ROLE_ACTIVE_WRITE.equals(c.getRole())).count());
    }

    @Test
    @DisplayName("AC5: 管理员可查合约台账与当前写入目标，非管理员访问被拒绝")
    void adminEndpointsServeAdminAndRejectNonAdmin() {
        MedicalActor admin = new MedicalActor();
        admin.setMedicalRole("admin");
        admin.setRoleKeys(Collections.singletonList("admin"));
        admin.setRealName("Admin");
        MedicalActor doctor = new MedicalActor();
        doctor.setMedicalRole("doctor");
        doctor.setRealName("Doc");

        List<MedicalContractRegistry> rowsList = Arrays.asList(
                contract(1L, "V1", V1, 1, MedicalContractRegistry.ROLE_ACTIVE_WRITE),
                contract(2L, "V2", V2, 1, MedicalContractRegistry.ROLE_PREPARING));
        when(registryMapper.selectAll(null)).thenReturn(rowsList);
        when(registryMapper.selectActiveWriteByGroup(1)).thenReturn(rowsList.get(0));

        when(actorResolver.current()).thenReturn(admin);
        JSONObject list = registryService.listContractsForAdmin();
        assertEquals(200, list.getIntValue("code"), "admin list: " + list);
        assertEquals(2, list.getJSONArray("contracts").size());
        JSONObject active = registryService.currentWriteContractForAdmin();
        assertEquals(200, active.getIntValue("code"));
        assertEquals(V1, active.getJSONObject("activeWrite").getString("contractAddress"));

        when(actorResolver.current()).thenReturn(doctor);
        assertEquals(403, registryService.listContractsForAdmin().getIntValue("code"));
        assertEquals(403, registryService.currentWriteContractForAdmin().getIntValue("code"));
        assertEquals(403, registryService.switchActiveWrite(2L).getIntValue("code"));
    }

    @Test
    @DisplayName("#123 AC6: 无查看权限的医生验真仍返回 403，不泄露任何严格验真结论，也不触发链查询")
    void verifyRecordRejectsUnauthorizedDoctorBeforeVerification() throws Exception {
        mockSignedReady();
        JSONObject evidenced = evidenceService.evidenceRecord(100L);
        assertEquals(200, evidenced.getIntValue("code"));
        int queriesBefore = gateway.queryCalls();

        MedicalActor stranger = new MedicalActor();
        stranger.setMedicalRole("doctor");
        stranger.setSysUserId(8L);
        stranger.setInfoId(8L);
        stranger.setRealName("OtherDoctor");
        when(actorResolver.current()).thenReturn(stranger);
        when(authorizationMapper.selectActive(100L, 8L)).thenReturn(null);

        JSONObject denied = evidenceService.verifyRecord(100L);
        assertEquals(403, denied.getIntValue("code"), denied.toJSONString());
        assertEquals("无权限查看该病历验真结果", denied.getString("msg"));
        assertFalse(denied.containsKey("verificationStatus"));
        assertFalse(denied.containsKey("trusted"));
        assertFalse(denied.containsKey("reasonCodes"));
        assertEquals(queriesBefore, gateway.queryCalls(), "权限拒绝前不得开始链上验真");
        verify(auditService).accessDenied("doctor", "OtherDoctor", "record:verify:100");
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        Field f = target.getClass().getDeclaredField(name);
        f.setAccessible(true);
        f.set(target, value);
    }
}
