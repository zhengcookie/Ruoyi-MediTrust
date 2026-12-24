package com.ruoyi.system.service.impl;

import com.ruoyi.system.domain.MedicalActor;
import com.ruoyi.system.domain.Appointments;
import com.ruoyi.system.domain.MedicalRecord;
import com.ruoyi.system.domain.MedicalRecordEvidence;
import com.ruoyi.system.domain.MedicalUserProfile;
import com.ruoyi.system.mapper.AppointmentsMapper;
import com.ruoyi.system.mapper.DepartmentMapper;
import com.ruoyi.system.mapper.HospitalMapper;
import com.ruoyi.system.mapper.InfoMapper;
import com.ruoyi.system.mapper.MedicalAuditLogMapper;
import com.ruoyi.system.mapper.MedicalRecordAuthorizationMapper;
import com.ruoyi.system.mapper.MedicalRecordEvidenceMapper;
import com.ruoyi.system.mapper.MedicalRecordMapper;
import com.ruoyi.system.mapper.MedicalRecordVersionMapper;
import com.ruoyi.system.mapper.MedicalUserProfileMapper;
import com.ruoyi.system.mapper.SysUserMapper;
import com.ruoyi.system.service.MedicalAuditService;
import com.ruoyi.system.service.MedicalRecordEvidenceService;
import com.ruoyi.system.service.MedicalActorResolver;
import com.ruoyi.system.service.VerificationCodeService;
import org.fisco.bcos.sdk.client.Client;
import org.fisco.bcos.sdk.client.protocol.response.BcosBlock;
import org.fisco.bcos.sdk.client.protocol.response.BlockNumber;
import org.fisco.bcos.sdk.client.protocol.response.TotalTransactionCount;
import org.fisco.bcos.sdk.crypto.keypair.CryptoKeyPair;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.lang.reflect.Field;
import java.math.BigInteger;
import java.util.Collections;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * T9 运营汇总（#24）。
 *
 * <p>判据落点：<br>
 * 1) 存证统计来自聚合查询，成功率口径 EVIDENCED/(EVIDENCED+FAILED)，FAILED 不计入成功率；<br>
 * 2) 非管理员被拒；<br>
 * 3) 链不可用时降级 {@code available=false} 且仍返回 200，不抛异常。
 * 控制器的 @PreAuthorize 在本仓库测不到，这里测服务层镜像 {@code requireAdmin}。
 */
@ExtendWith(MockitoExtension.class)
class T9EvidenceSummaryTest {

    @Mock private InfoMapper infoMapper;
    @Mock private AppointmentsMapper appointmentsMapper;
    @Mock private MedicalRecordMapper medicalRecordMapper;
    @Mock private MedicalUserProfileMapper profileMapper;
    @Mock private SysUserMapper sysUserMapper;
    @Mock private MedicalActorResolver actorResolver;
    @Mock private VerificationCodeService verificationCodeService;
    @Mock private MedicalAuditService auditService;
    @Mock private HospitalMapper hospitalMapper;
    @Mock private DepartmentMapper departmentMapper;
    @Mock private MedicalRecordAuthorizationMapper authorizationMapper;
    @Mock private MedicalRecordVersionMapper versionMapper;
    @Mock private MedicalRecordEvidenceService evidenceService;
    @Mock private MedicalRecordEvidenceMapper evidenceMapper;
    @Mock private MedicalAuditLogMapper auditLogMapper;
    @Mock private Client client;
    @Mock private CryptoKeyPair cryptoKeyPair;

    private BlockServiceImpl svc;

    @BeforeEach
    void setUp() throws Exception {
        svc = new BlockServiceImpl();
        set("infoMapper", infoMapper);
        set("appointmentsMapper", appointmentsMapper);
        set("medicalRecordMapper", medicalRecordMapper);
        set("profileMapper", profileMapper);
        set("sysUserMapper", sysUserMapper);
        set("actorResolver", actorResolver);
        set("verificationCodeService", verificationCodeService);
        set("auditService", auditService);
        set("hospitalMapper", hospitalMapper);
        set("departmentMapper", departmentMapper);
        set("authorizationMapper", authorizationMapper);
        set("versionMapper", versionMapper);
        set("evidenceService", evidenceService);
        set("evidenceMapper", evidenceMapper);
        set("auditLogMapper", auditLogMapper);
        ChainGatewayTestSupport.install(svc, client, cryptoKeyPair);
}

    private void set(String name, Object value) throws Exception {
        Field field = BlockServiceImpl.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(svc, value);
    }

    private MedicalUserProfile profile(String role) {
        MedicalUserProfile p = new MedicalUserProfile();
        p.setSysUserId(3L);
        p.setInfoId(3L);
        p.setMedicalRole(role);
        p.setRealName("王管理");
        p.setStatus("0");
        return p;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> child(Map<String, Object> root, String key) {
        return (Map<String, Object>) root.get(key);
    }

    @Test
    @DisplayName("T9: 存证统计口径正确，FAILED 不计入成功率")
    void evidenceAggregation() {
        when(actorResolver.current()).thenReturn(actor("admin"));
        when(evidenceMapper.countByStatus(MedicalRecordEvidence.STATUS_PENDING)).thenReturn(3);
        when(evidenceMapper.countByStatus(MedicalRecordEvidence.STATUS_EVIDENCED)).thenReturn(6);
        when(evidenceMapper.countByStatus(MedicalRecordEvidence.STATUS_FAILED)).thenReturn(2);
        when(evidenceMapper.selectLatestEvidenceTime()).thenReturn(1767225600L);
        when(profileMapper.countByMedicalRole(anyString())).thenReturn(1);
        when(appointmentsMapper.countByStatus(anyString())).thenReturn(4);
        when(medicalRecordMapper.countByStatus(anyString())).thenReturn(2);
        when(client.getBlockNumber()).thenReturn(null);

        Map<String, Object> out = svc.getEvidenceSummary();

        assertEquals(200, out.get("code"));
        assertFalse((Boolean) out.get("available"), "探活响应为 null 不能算链可用");
        Map<String, Object> evidence = child(out, "evidence");
        assertEquals(3, evidence.get("pending"));
        assertEquals(6, evidence.get("evidenced"));
        assertEquals(2, evidence.get("failed"));
        assertEquals(11L, evidence.get("total"));
        // 6 / (6 + 2) = 75.0；FAILED 不能让成功率变成 100
        assertEquals(75.0, evidence.get("successRate"));
        assertEquals(1767225600L, evidence.get("latestEvidenceTime"));
    }

    @Test
    @DisplayName("T9: 只有 PENDING、没有已完成存证时成功率为 0")
    void successRateZeroWhenNothingFinished() {
        when(actorResolver.current()).thenReturn(actor("admin"));
        when(evidenceMapper.countByStatus(MedicalRecordEvidence.STATUS_PENDING)).thenReturn(5);
        when(evidenceMapper.countByStatus(MedicalRecordEvidence.STATUS_EVIDENCED)).thenReturn(0);
        when(evidenceMapper.countByStatus(MedicalRecordEvidence.STATUS_FAILED)).thenReturn(0);
        when(profileMapper.countByMedicalRole(anyString())).thenReturn(0);
        when(appointmentsMapper.countByStatus(anyString())).thenReturn(0);
        when(medicalRecordMapper.countByStatus(anyString())).thenReturn(0);

        Map<String, Object> out = svc.getEvidenceSummary();

        assertEquals(0.0, child(out, "evidence").get("successRate"));
    }

    @Test
    @DisplayName("T9: 用户/挂号/病历状态分布字段齐全")
    @SuppressWarnings("unchecked")
    void operationDistributions() {
        when(actorResolver.current()).thenReturn(actor("admin"));
        when(evidenceMapper.countByStatus(anyString())).thenReturn(0);
        when(profileMapper.countByMedicalRole("patient")).thenReturn(11);
        when(profileMapper.countByMedicalRole("doctor")).thenReturn(5);
        when(profileMapper.countByMedicalRole("admin")).thenReturn(2);
        when(appointmentsMapper.countByStatus(Appointments.STATUS_SCHEDULED)).thenReturn(7);
        when(appointmentsMapper.countByStatus(Appointments.STATUS_COMPLETED)).thenReturn(3);
        when(appointmentsMapper.countByStatus(Appointments.STATUS_CANCELLED)).thenReturn(1);
        when(medicalRecordMapper.countByStatus(MedicalRecord.STATUS_DRAFT)).thenReturn(4);
        when(medicalRecordMapper.countByStatus(MedicalRecord.STATUS_COMPLETED)).thenReturn(2);
        when(medicalRecordMapper.countByStatus(MedicalRecord.STATUS_SIGNED)).thenReturn(1);
        when(medicalRecordMapper.countByStatus(MedicalRecord.STATUS_EVIDENCED)).thenReturn(6);
        when(medicalRecordMapper.countByStatus(MedicalRecord.STATUS_VOID)).thenReturn(1);

        Map<String, Object> out = svc.getEvidenceSummary();
        Map<String, Object> operations = child(out, "operations");
        Map<String, Object> users = child(operations, "users");
        assertEquals(11, users.get("patient"));
        assertEquals(5, users.get("doctor"));
        assertEquals(2, users.get("admin"));
        Map<String, Object> appointmentStatus = child(operations, "appointmentStatus");
        assertEquals(7, appointmentStatus.get("SCHEDULED"));
        assertEquals(3, appointmentStatus.get("COMPLETED"));
        assertEquals(1, appointmentStatus.get("CANCELLED"));
        Map<String, Object> recordStatus = child(operations, "medicalRecordStatus");
        assertEquals(4, recordStatus.get("DRAFT"));
        assertEquals(6, recordStatus.get("EVIDENCED"));
        assertEquals(1, recordStatus.get("VOID"));
    }

    @Test
    @DisplayName("T9: 非管理员被拒，且不触达统计查询")
    void nonAdminRejected() {
        when(actorResolver.current()).thenReturn(actor("patient"));

        Map<String, Object> out = svc.getEvidenceSummary();

        assertEquals(403, out.get("code"));
        assertFalse((Boolean) out.get("available"));
        verify(evidenceMapper, never()).countByStatus(anyString());
        verify(auditService).accessDenied("patient", "王管理", "运营汇总");
    }

    @Test
    @DisplayName("T9: 链不可用时降级 available=false，接口仍返回本地聚合结果")
    void chainDownDegradesGracefully() {
        when(actorResolver.current()).thenReturn(actor("admin"));
        when(evidenceMapper.countByStatus(MedicalRecordEvidence.STATUS_PENDING)).thenReturn(1);
        when(evidenceMapper.countByStatus(MedicalRecordEvidence.STATUS_EVIDENCED)).thenReturn(2);
        when(evidenceMapper.countByStatus(MedicalRecordEvidence.STATUS_FAILED)).thenReturn(0);
        when(profileMapper.countByMedicalRole(anyString())).thenReturn(0);
        when(appointmentsMapper.countByStatus(anyString())).thenReturn(0);
        when(medicalRecordMapper.countByStatus(anyString())).thenReturn(0);
        when(client.getBlockNumber()).thenThrow(new RuntimeException("chain down"));

        Map<String, Object> out = svc.getEvidenceSummary();

        assertEquals(200, out.get("code"));
        assertEquals(false, out.get("available"));
        Map<String, Object> evidence = child(out, "evidence");
        assertNotNull(evidence);
        assertEquals(2, evidence.get("evidenced"));
    }

    @Test
    @DisplayName("T9: 节点返回真实区块高度时才标记链可用")
    void reachableNodeReportsAvailable() {
        when(actorResolver.current()).thenReturn(actor("admin"));
        when(evidenceMapper.countByStatus(anyString())).thenReturn(0);
        when(profileMapper.countByMedicalRole(anyString())).thenReturn(0);
        when(appointmentsMapper.countByStatus(anyString())).thenReturn(0);
        when(medicalRecordMapper.countByStatus(anyString())).thenReturn(0);
        BlockNumber height = new BlockNumber();
        height.setResult("0x64");
        when(client.getBlockNumber()).thenReturn(height);

        Map<String, Object> out = svc.getEvidenceSummary();

        assertEquals(200, out.get("code"));
        assertTrue((Boolean) out.get("available"));
    }

    @Test
    @DisplayName("T9: 节点返回非空响应但原始高度为空时不可用")
    void emptyRawBlockHeightReportsUnavailable() {
        when(actorResolver.current()).thenReturn(actor("admin"));
        when(evidenceMapper.countByStatus(anyString())).thenReturn(0);
        when(profileMapper.countByMedicalRole(anyString())).thenReturn(0);
        when(appointmentsMapper.countByStatus(anyString())).thenReturn(0);
        when(medicalRecordMapper.countByStatus(anyString())).thenReturn(0);
        when(client.getBlockNumber()).thenReturn(new BlockNumber());

        Map<String, Object> out = svc.getEvidenceSummary();

        assertEquals(200, out.get("code"));
        assertFalse((Boolean) out.get("available"));
    }

    @Test
    @DisplayName("T9: 链上交易总数超过有符号 64 位范围时不截断、不降级")
    void blockchainInfoKeepsTransactionCountBeyondSignedLong() {
        BlockNumber height = new BlockNumber();
        height.setResult("0x64");
        when(client.getBlockNumber()).thenReturn(height);
        BcosBlock block = new BcosBlock();
        BcosBlock.Block header = new BcosBlock.Block();
        header.setTransactions(Collections.emptyList());
        block.setResult(header);
        when(client.getBlockByNumber(BigInteger.valueOf(100), true)).thenReturn(block);
        TotalTransactionCount totals = new TotalTransactionCount();
        TotalTransactionCount.TransactionCountInfo info = new TotalTransactionCount.TransactionCountInfo();
        info.setTxSum("0x10000000000000000");
        totals.setResult(info);
        when(client.getTotalTransactionCount()).thenReturn(totals);

        Map<String, Object> out = svc.getBlockchainInfo();

        assertEquals(Boolean.TRUE, out.get("available"));
        assertEquals(new BigInteger("10000000000000000", 16), out.get("transactionCount"));
        assertEquals(BigInteger.valueOf(100), out.get("blockNumber"));
    }
    @Test
    @DisplayName("T9: 链上元数据不把空原始高度误当作创世块并标记可用")
    void blockchainInfoRejectsEmptyRawBlockHeight() {
        when(client.getBlockNumber()).thenReturn(new BlockNumber());
        BcosBlock block = new BcosBlock();
        BcosBlock.Block header = new BcosBlock.Block();
        header.setTransactions(Collections.emptyList());
        block.setResult(header);
        // 旧实现会把空原始结果解码成零并继续走到创世块；这些桩让该错误路径可观测。
        lenient().when(client.getBlockByNumber(BigInteger.ZERO, true)).thenReturn(block);
        TotalTransactionCount totals = new TotalTransactionCount();
        TotalTransactionCount.TransactionCountInfo info = new TotalTransactionCount.TransactionCountInfo();
        info.setTxSum("0x1");
        totals.setResult(info);
        lenient().when(client.getTotalTransactionCount()).thenReturn(totals);

        Map<String, Object> out = svc.getBlockchainInfo();

        assertEquals(Boolean.FALSE, out.get("available"));
        assertEquals(0, out.get("blockNumber"));
        assertEquals(0, out.get("transactionCount"));
    }

    private MedicalActor actor(String role) {
        return MedicalActor.of(profile(role));
    }

}
