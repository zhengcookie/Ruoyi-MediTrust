package com.ruoyi.system.service.impl;

import com.ruoyi.system.contract.MedicalEvidence;
import com.ruoyi.system.service.blockchain.BlockchainEvidenceGateway;
import com.ruoyi.system.service.blockchain.ChainTransactionReceipt;
import com.ruoyi.system.service.blockchain.EvidenceOnChainReceipt;
import com.ruoyi.system.service.blockchain.EvidenceStoreCommand;
import org.fisco.bcos.sdk.abi.datatypes.generated.tuples.generated.Tuple8;
import org.fisco.bcos.sdk.client.Client;
import org.fisco.bcos.sdk.client.protocol.response.BcosTransactionReceipt;
import org.fisco.bcos.sdk.crypto.keypair.CryptoKeyPair;
import org.fisco.bcos.sdk.model.TransactionReceipt;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.lang.reflect.Field;
import java.math.BigInteger;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class BlockchainGatewayMultiContractTest {

    private static final String V1_ADDR = "0x1111111111111111111111111111111111111111";
    private static final String V2_ADDR = "0x2222222222222222222222222222222222222222";
    private static final Pattern TX_HASH_PATTERN = Pattern.compile("^0x[0-9a-fA-F]{64}$");

    @Test
    @DisplayName("AC3: 假网关按合约地址隔离存证，模拟交易哈希为 0x+64 位十六进制")
    void fakeGatewayIsolatesContractsAndProducesValidTxHashes() throws Exception {
        FakeBlockchainEvidenceGateway fake = new FakeBlockchainEvidenceGateway();
        EvidenceStoreCommand cmd = cmd(100L, 1, "hash-a", "sig-a", "pub-a");

        EvidenceOnChainReceipt r1 = fake.storeEvidenceAt(V1_ADDR, cmd);
        EvidenceOnChainReceipt r2 = fake.storeEvidenceAt(V2_ADDR, cmd);

        assertNotNull(r1.getTxHash());
        assertNotNull(r2.getTxHash());
        assertNotEquals(r1.getTxHash(), r2.getTxHash());
        assertTrue(TX_HASH_PATTERN.matcher(r1.getTxHash()).matches(), r1.getTxHash());
        assertTrue(TX_HASH_PATTERN.matcher(r2.getTxHash()).matches(), r2.getTxHash());
        assertEquals(V1_ADDR, r1.getContractAddress());
        assertEquals(V2_ADDR, r2.getContractAddress());

        assertEquals("EVIDENCED", fake.queryEvidenceAt(V1_ADDR, 100L, 1, "hash-a").getStatus());
        assertEquals("EVIDENCED", fake.queryEvidenceAt(V2_ADDR, 100L, 1, "hash-a").getStatus());
        assertEquals("sig-a", fake.queryEvidenceAt(V1_ADDR, 100L, 1, "hash-a").getDoctorSignature());

        EvidenceOnChainReceipt r1Only = fake.storeEvidenceAt(V1_ADDR, cmd(101L, 1, "hash-b", "sig-b", "pub-b"));
        assertEquals("EVIDENCED", fake.queryEvidenceAt(V1_ADDR, 101L, 1, "hash-b").getStatus());
        assertEquals("NOT_FOUND", fake.queryEvidenceAt(V2_ADDR, 101L, 1, "hash-b").getStatus());
        assertEquals("NOT_FOUND", fake.queryEvidence(100L, 1, "hash-a").getStatus(), "未写入默认合约时默认查询不可见");

        // 默认写路径与旧接口兼容
        EvidenceOnChainReceipt defaultStored = fake.storeEvidence(cmd(102L, 1, "hash-c", "s", "p"));
        assertEquals(FakeBlockchainEvidenceGateway.DEFAULT_CONTRACT_ADDRESS, defaultStored.getContractAddress());
        assertEquals("EVIDENCED", fake.queryEvidence(102L, 1, "hash-c").getStatus());
        assertEquals("EVIDENCED", fake.queryEvidenceWithTx(102L, 1, "hash-c").getStatus());
        assertTrue(TX_HASH_PATTERN.matcher(r1Only.getTxHash()).matches());
    }

    @Test
    @DisplayName("AC4: 假网关可按交易哈希查回执，并可配置 null status、非0 status、目标地址与缺失回执")
    void fakeGatewayConfigurableTxReceipts() throws Exception {
        FakeBlockchainEvidenceGateway fake = new FakeBlockchainEvidenceGateway();
        EvidenceOnChainReceipt stored = fake.storeEvidenceAt(V1_ADDR, cmd(200L, 1, "h200", "sig", "pub"));
        String txHash = stored.getTxHash();

        ChainTransactionReceipt ok = fake.queryTransactionReceipt(txHash);
        assertNotNull(ok);
        assertEquals(txHash, ok.getTxHash());
        assertEquals("0x0", ok.getStatus());
        assertEquals(V1_ADDR, ok.getTo(), "默认回执 to 为实际写入合约地址");
        assertEquals(stored.getBlockNumber(), ok.getBlockNumber());

        // 模拟 status == null（可在存证后动态注入）
        fake.setTxReceiptStatus(null);
        ChainTransactionReceipt nullStatus = fake.queryTransactionReceipt(txHash);
        assertNotNull(nullStatus);
        assertNull(nullStatus.getStatus());

        // 模拟非 0 失败状态
        fake.setTxReceiptStatus("0x1");
        assertEquals("0x1", fake.queryTransactionReceipt(txHash).getStatus());

        // 模拟目标合约地址不符
        fake.setTxReceiptStatus("0x0");
        fake.setTxReceiptTo(V2_ADDR);
        assertEquals(V2_ADDR, fake.queryTransactionReceipt(txHash).getTo());

        // 模拟区块高度不符
        fake.setTxReceiptTo(null);
        fake.setTxReceiptBlockNumber("0x999");
        assertEquals("0x999", fake.queryTransactionReceipt(txHash).getBlockNumber());

        // 模拟链上查不到回执（返回 null）
        fake.setTxReceiptMissing(true);
        assertNull(fake.queryTransactionReceipt(txHash));
        assertNull(fake.queryTransactionReceipt("0x" + "0".repeat(64)));

        // storeEvidence 返回状态也可配置为 null 供写路径测试
        fake.setStoreReceiptStatus(null);
        EvidenceOnChainReceipt nullStoreStatus = fake.storeEvidence(cmd(201L, 1, "h201", "sig", "pub"));
        assertNull(nullStoreStatus.getStatus());
    }

    @Test
    @DisplayName("AC2: FISCO queryEvidenceAt 读取传入合约地址，旧 queryEvidence 仍读默认地址")
    void fiscoQueryEvidenceAtUsesGivenAddress() throws Exception {
        FiscoBlockchainEvidenceGateway fisco = fiscoGateway(V1_ADDR);
        MedicalEvidence v1Contract = mock(MedicalEvidence.class);
        MedicalEvidence v2Contract = mock(MedicalEvidence.class);
        when(v1Contract.getEvidence(any(), any(), any())).thenReturn(tuple("h-old", "sig-old", "pub-old"));
        when(v2Contract.getEvidence(any(), any(), any())).thenReturn(tuple("h-new", "sig-new", "pub-new"));

        try (MockedStatic<MedicalEvidence> ms = mockStatic(MedicalEvidence.class)) {
            ms.when(() -> MedicalEvidence.load(eq(V1_ADDR), any(), any())).thenReturn(v1Contract);
            ms.when(() -> MedicalEvidence.load(eq(V2_ADDR), any(), any())).thenReturn(v2Contract);

            EvidenceOnChainReceipt atV2 = fisco.queryEvidenceAt(V2_ADDR, 100L, 1, "h-new");
            assertEquals("EVIDENCED", atV2.getStatus());
            assertEquals("h-new", atV2.getContentHash());
            assertEquals("sig-new", atV2.getDoctorSignature());
            assertEquals(V2_ADDR, atV2.getContractAddress());

            EvidenceOnChainReceipt legacy = fisco.queryEvidence(100L, 1, "h-old");
            assertEquals("h-old", legacy.getContentHash());
            assertEquals(V1_ADDR, legacy.getContractAddress());

            EvidenceOnChainReceipt atV1 = fisco.queryEvidenceAt(V1_ADDR, 100L, 1, "h-old");
            assertEquals("sig-old", atV1.getDoctorSignature());
            assertEquals(V1_ADDR, atV1.getContractAddress());
            verify(v2Contract, times(1)).getEvidence(any(), any(), any());
        }
    }

    @Test
    @DisplayName("AC2: FISCO queryTransactionReceipt 透传链上真实 status/to/blockNumber，空回执返回 null")
    void fiscoQueryTransactionReceiptMapsFields() throws Exception {
        FiscoBlockchainEvidenceGateway fisco = fiscoGateway(V1_ADDR);
        Client client = getField(fisco, "client", Client.class);
        String txHash = "0x" + "a".repeat(64);

        TransactionReceipt tr = new TransactionReceipt();
        tr.setTransactionHash(txHash);
        tr.setBlockNumber("0x10");
        tr.setFrom("0xfrom");
        tr.setTo(V1_ADDR.toUpperCase().replace("0X", "0x"));
        tr.setStatus("0x1");
        BcosTransactionReceipt resp = new BcosTransactionReceipt();
        resp.setResult(tr);
        when(client.getTransactionReceipt(txHash)).thenReturn(resp);

        ChainTransactionReceipt mapped = fisco.queryTransactionReceipt(txHash);
        assertNotNull(mapped);
        assertEquals(txHash, mapped.getTxHash());
        assertEquals("0x1", mapped.getStatus());
        assertEquals(tr.getTo(), mapped.getTo());
        assertEquals("0x10", mapped.getBlockNumber());
        assertEquals("0xfrom", mapped.getFrom());

        // 回执 status 为 null 时原样保留 null（不吞掉、不冒充成功）
        tr.setStatus(null);
        assertNull(fisco.queryTransactionReceipt(txHash).getStatus());

        // 链上无回执 -> Optional.empty -> null
        BcosTransactionReceipt empty = new BcosTransactionReceipt();
        when(client.getTransactionReceipt("0xmissing")).thenReturn(empty);
        assertNull(fisco.queryTransactionReceipt("0xmissing"));

        // 链读取接口抛异常时不吞异常（供上层区分 CHAIN_UNAVAILABLE）
        when(client.getTransactionReceipt("0xdown")).thenThrow(new RuntimeException("connection refused"));
        assertThrows(RuntimeException.class, () -> fisco.queryTransactionReceipt("0xdown"));
    }

    @Test
    @DisplayName("接口向后兼容：只实现旧方法的自定义网关仍可编译调用，新默认方法不静默退回错地址")
    void legacyGatewaySignaturesRemainUsable() {
        BlockchainEvidenceGateway legacyOnly = new BlockchainEvidenceGateway() {
            @Override
            public EvidenceOnChainReceipt storeEvidence(EvidenceStoreCommand command) {
                return new EvidenceOnChainReceipt();
            }
            @Override
            public EvidenceOnChainReceipt queryEvidence(Long recordId, Integer versionNo, String contentHash) {
                EvidenceOnChainReceipt r = new EvidenceOnChainReceipt();
                r.setStatus("LEGACY");
                return r;
            }
        };
        assertEquals("LEGACY", assertDoesNotThrow(() -> legacyOnly.queryEvidence(1L, 1, "h")).getStatus());
        assertEquals("LEGACY", assertDoesNotThrow(() -> legacyOnly.queryEvidenceWithTx(1L, 1, "h")).getStatus());
        assertThrows(UnsupportedOperationException.class,
                () -> legacyOnly.queryEvidenceAt(V2_ADDR, 1L, 1, "h"));
        assertThrows(UnsupportedOperationException.class,
                () -> legacyOnly.queryTransactionReceipt("0x" + "0".repeat(64)));
    }

    @Test
    @DisplayName("AC4: 假网关支持对未经过 storeEvidence 的任意 txHash 注入回执")
    void fakeGatewaySupportsArbitraryTxHashReceipt() throws Exception {
        FakeBlockchainEvidenceGateway fake = new FakeBlockchainEvidenceGateway();
        String historicalTx = "0x" + "b".repeat(64);
        assertNull(fake.queryTransactionReceipt(historicalTx));
        ChainTransactionReceipt r = new ChainTransactionReceipt();
        r.setTxHash(historicalTx);
        r.setStatus(null);
        r.setTo(V2_ADDR);
        r.setBlockNumber("77");
        fake.putTxReceipt(historicalTx, r);
        ChainTransactionReceipt got = fake.queryTransactionReceipt(historicalTx);
        assertNotNull(got);
        assertNull(got.getStatus());
        assertEquals(V2_ADDR, got.getTo());
        assertEquals("77", got.getBlockNumber());
    }

    private static FiscoBlockchainEvidenceGateway fiscoGateway(String addr) throws Exception {
        FiscoBlockchainEvidenceGateway g = new FiscoBlockchainEvidenceGateway();
        setField(g, "client", mock(Client.class));
        setField(g, "cryptoKeyPair", mock(CryptoKeyPair.class));
        setField(g, "evidenceContractAddress", addr);
        return g;
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        Field f = target.getClass().getDeclaredField(name);
        f.setAccessible(true);
        f.set(target, value);
    }

    private static <T> T getField(Object target, String name, Class<T> type) throws Exception {
        Field f = target.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return type.cast(f.get(target));
    }

    private static EvidenceStoreCommand cmd(Long id, Integer ver, String hash, String sig, String pub) {
        EvidenceStoreCommand c = new EvidenceStoreCommand();
        c.setRecordId(id);
        c.setVersionNo(ver);
        c.setContentHash(hash);
        c.setDoctorSignature(sig);
        c.setSignerPubKey(pub);
        return c;
    }

    private static Tuple8<BigInteger, BigInteger, String, String, String, String, BigInteger, Boolean> tuple(String hash, String sig, String pub) {
        return new Tuple8<>(BigInteger.valueOf(100), BigInteger.valueOf(1), hash, sig, pub,
                V1_ADDR, BigInteger.valueOf(1710000000000L), Boolean.TRUE);
    }
}
