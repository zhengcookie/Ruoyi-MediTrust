package com.ruoyi.system.service.impl;

import com.ruoyi.system.contract.MedicalEvidence;
import com.ruoyi.system.service.blockchain.EvidenceOnChainReceipt;
import org.fisco.bcos.sdk.abi.datatypes.generated.tuples.generated.Tuple8;
import org.fisco.bcos.sdk.client.Client;
import org.fisco.bcos.sdk.client.protocol.response.BcosBlock;
import org.fisco.bcos.sdk.client.protocol.response.BcosTransactionReceipt;
import org.fisco.bcos.sdk.client.protocol.response.BlockNumber;
import org.fisco.bcos.sdk.crypto.hash.Keccak256;
import org.fisco.bcos.sdk.utils.Numeric;
import org.fisco.bcos.sdk.model.TransactionReceipt;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.lang.reflect.Field;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 锁住评审指出的两件事：
 * 1) 普通验真（queryEvidence）不扫区块，只有恢复路径（queryEvidenceWithTx）才回找原始交易；
 * 2) 回找有区块窗口上界，并按存证键缓存结果，链再长也不会退化成每次请求全链扫描。
 */
class FiscoBlockchainEvidenceGatewayTest {

    private static final String CONTRACT = "0x1234567890abcdef1234567890abcdef12345678";
    private static final String HASH = "hash-1";

    private Client client;
    private org.fisco.bcos.sdk.crypto.keypair.CryptoKeyPair cryptoKeyPair;
    private FiscoBlockchainEvidenceGateway gateway;

    @BeforeEach
    void setUp() throws Exception {
        client = mock(Client.class);
        cryptoKeyPair = mock(org.fisco.bcos.sdk.crypto.keypair.CryptoKeyPair.class);
        gateway = new FiscoBlockchainEvidenceGateway();
        set("client", client);
        set("cryptoKeyPair", cryptoKeyPair);
        set("evidenceContractAddress", CONTRACT);
        set("txRecoveryMaxBlocks", 5L);
    }

    private void set(String name, Object value) throws Exception {
        Field f = FiscoBlockchainEvidenceGateway.class.getDeclaredField(name);
        f.setAccessible(true);
        f.set(gateway, value);
    }

    private String expectedKey() {
        byte[] id = pad32(BigInteger.valueOf(100));
        byte[] ver = pad32(BigInteger.valueOf(1));
        byte[] hashBytes = HASH.getBytes(StandardCharsets.UTF_8);
        byte[] packed = new byte[64 + hashBytes.length];
        System.arraycopy(id, 0, packed, 0, 32);
        System.arraycopy(ver, 0, packed, 32, 32);
        System.arraycopy(hashBytes, 0, packed, 64, hashBytes.length);
        String k = Keccak256.calculateHash(packed).toLowerCase();
        return k.startsWith("0x") ? k.substring(2) : k;
    }

    private byte[] pad32(BigInteger value) {
        byte[] raw = value.toByteArray();
        byte[] out = new byte[32];
        if (raw.length >= 32) {
            System.arraycopy(raw, raw.length - 32, out, 0, 32);
        } else {
            System.arraycopy(raw, 0, out, 32 - raw.length, raw.length);
        }
        return out;
    }

    private BlockNumber tip(long blockNo) {
        BlockNumber bn = new BlockNumber();
        bn.setResult("0x" + Long.toHexString(blockNo));
        return bn;
    }

    /** 每个区块最多放一笔交易；blockTxs 决定某块里的交易哈希 */
    private void stubChain(long tip, Map<Long, String> blockTxs, String matchingTx, long matchingBlock) {
        stubChain(tip, blockTxs, matchingTx, matchingBlock, true);
    }

    private void stubChain(long tip, Map<Long, String> blockTxs, String matchingTx, long matchingBlock, boolean fullLayout) {
        when(client.getBlockNumber()).thenReturn(tip(tip));
        when(client.getBlockByNumber(any(BigInteger.class), anyBoolean())).thenAnswer(inv -> {
            BigInteger n = inv.getArgument(0);
            BcosBlock block = new BcosBlock();
            BcosBlock.Block b = new BcosBlock.Block();
            List<BcosBlock.TransactionResult> txs = new ArrayList<>();
            String tx = blockTxs.get(n.longValue());
            if (tx != null) {
                txs.add(new BcosBlock.TransactionHash(tx));
            }
            b.setTransactions(txs);
            block.setResult(b);
            return block;
        });
        when(client.getTransactionReceipt(anyString())).thenAnswer(inv -> {
            String tx = inv.getArgument(0);
            BcosTransactionReceipt resp = new BcosTransactionReceipt();
            TransactionReceipt r = new TransactionReceipt();
            r.setTransactionHash(tx);
            r.setStatus("0x0");
            if (tx.equals(matchingTx)) {
                TransactionReceipt.Logs log = new TransactionReceipt.Logs();
                log.setAddress(CONTRACT);
                List<String> topics = new ArrayList<>();
                if (fullLayout) {
                    String sigTopic = Keccak256.calculateHash(
                            "EvidenceStored(bytes32,uint256,uint256,string,address)".getBytes(StandardCharsets.UTF_8))
                            .toLowerCase();
                    topics.add("0x" + sigTopic);
                    topics.add("0x" + expectedKey());
                    topics.add("0x" + toHex64(100L));
                    topics.add("0x" + toHex64(1L));
                    log.setData(encodeStringAndAddress(HASH, CONTRACT));
                } else {
                    topics.add("0xevent-signature");
                    topics.add("0x" + expectedKey());
                }
                log.setTopics(topics);
                r.setLogs(Collections.singletonList(log));
                r.setBlockNumber("0x" + Long.toHexString(matchingBlock));
            } else {
                r.setLogs(Collections.emptyList());
                r.setBlockNumber("0x" + Long.toHexString(matchingBlock));
            }
            resp.setResult(r);
            return resp;
        });
    }

    private static String toHex64(long v) {
        return String.format("%064x", v);
    }

    private static String encodeStringAndAddress(String text, String address) {
        org.fisco.bcos.sdk.abi.datatypes.Function fn = new org.fisco.bcos.sdk.abi.datatypes.Function(
                "EvidenceStored",
                java.util.Arrays.<org.fisco.bcos.sdk.abi.datatypes.Type>asList(
                        new org.fisco.bcos.sdk.abi.datatypes.Utf8String(text),
                        new org.fisco.bcos.sdk.abi.datatypes.Address(address)),
                Collections.emptyList());
        String full = new org.fisco.bcos.sdk.abi.FunctionEncoder(
                new org.fisco.bcos.sdk.crypto.CryptoSuite(org.fisco.bcos.sdk.model.CryptoType.ECDSA_TYPE)).encode(fn);
        String hex = full.startsWith("0x") ? full.substring(2) : full;
        return "0x" + hex.substring(8);
    }

    private Tuple8<BigInteger, BigInteger, String, String, String, String, BigInteger, Boolean> existingEvidence() {
        return new Tuple8<>(BigInteger.valueOf(100), BigInteger.valueOf(1), HASH, "sig", "pub",
                CONTRACT, BigInteger.valueOf(1710000000000L), Boolean.TRUE);
    }

    @Test
    @DisplayName("普通验真 queryEvidence 只读合约，不扫描区块也不拉交易回执")
    void plainQueryEvidenceDoesNotScanBlocks() throws Exception {
        MedicalEvidence contract = mock(MedicalEvidence.class);
        when(contract.getEvidence(any(), any(), anyString())).thenReturn(existingEvidence());
        EvidenceOnChainReceipt out;
        try (MockedStatic<MedicalEvidence> ms = mockStatic(MedicalEvidence.class)) {
            ms.when(() -> MedicalEvidence.load(anyString(), any(), any())).thenReturn(contract);
            out = gateway.queryEvidence(100L, 1, HASH);
        }
        assertEquals("EVIDENCED", out.getStatus());
        assertEquals(HASH, out.getContentHash());
        verify(client, never()).getBlockNumber();
        verify(client, never()).getBlockByNumber(any(), anyBoolean());
        verify(client, never()).getTransactionReceipt(anyString());
    }

    @Test
    @DisplayName("恢复路径的回扫有上界：超出窗口的旧事件不再被扫描，txHash 留空而不是全链扫到 0")
    void recoveryScanIsBoundedToWindow() throws Exception {
        Map<Long, String> txs = new HashMap<>();
        // 匹配事件在块 90；链尖 100，窗口 5 只覆盖 96..100
        txs.put(90L, "0xtx90");
        stubChain(100L, txs, "0xtx90", 90L);
        MedicalEvidence contract = mock(MedicalEvidence.class);
        when(contract.getEvidence(any(), any(), anyString())).thenReturn(existingEvidence());
        EvidenceOnChainReceipt out;
        try (MockedStatic<MedicalEvidence> ms = mockStatic(MedicalEvidence.class)) {
            ms.when(() -> MedicalEvidence.load(anyString(), any(), any())).thenReturn(contract);
            out = gateway.queryEvidenceWithTx(100L, 1, HASH);
        }
        assertEquals("EVIDENCED", out.getStatus());
        assertNull(out.getTxHash(), "窗口外的原始交易不能伪造回执");
        // 只查 5 个区块：100..96
        verify(client, times(5)).getBlockByNumber(any(), anyBoolean());
        verify(client, never()).getBlockByNumber(eq(BigInteger.valueOf(95)), anyBoolean());
        verify(client, never()).getBlockByNumber(eq(BigInteger.valueOf(0)), anyBoolean());
    }

    @Test
    @DisplayName("恢复路径在窗口内找到事件时回填 txHash/blockNumber，并缓存结果：第二次不再扫链")
    void recoveryFindsTxInWindowAndCachesResult() throws Exception {
        Map<Long, String> txs = new HashMap<>();
        txs.put(98L, "0xtx98");
        stubChain(100L, txs, "0xtx98", 98L);
        MedicalEvidence contract = mock(MedicalEvidence.class);
        when(contract.getEvidence(any(), any(), anyString())).thenReturn(existingEvidence());
        try (MockedStatic<MedicalEvidence> ms = mockStatic(MedicalEvidence.class)) {
            ms.when(() -> MedicalEvidence.load(anyString(), any(), any())).thenReturn(contract);
            EvidenceOnChainReceipt first = gateway.queryEvidenceWithTx(100L, 1, HASH);
            assertEquals("0xtx98", first.getTxHash());
            assertEquals("0x62", first.getBlockNumber());
            verify(client, times(1)).getBlockNumber();
            // 第二次命中缓存：不再读链尖、不再拉区块/回执
            EvidenceOnChainReceipt second = gateway.queryEvidenceWithTx(100L, 1, HASH);
            assertEquals("0xtx98", second.getTxHash());
            assertEquals("0x62", second.getBlockNumber());
            verify(client, times(1)).getBlockNumber();
            verify(client, times(3)).getBlockByNumber(any(), anyBoolean()); // 100, 99, 98
        }
    }

    @Test
    @DisplayName("#126：恢复路径没找到事件时不写负缓存，后续（对账）重试必须重新扫链才能发现新落块的存证事件")
    void recoveryNotFoundIsNotCached() throws Exception {
        stubChain(100L, new HashMap<>(), "0xtx-none", 0L);
        MedicalEvidence contract = mock(MedicalEvidence.class);
        when(contract.getEvidence(any(), any(), anyString())).thenReturn(existingEvidence());
        try (MockedStatic<MedicalEvidence> ms = mockStatic(MedicalEvidence.class)) {
            ms.when(() -> MedicalEvidence.load(anyString(), any(), any())).thenReturn(contract);
            EvidenceOnChainReceipt first = gateway.queryEvidenceWithTx(100L, 1, HASH);
            assertNull(first.getTxHash());
            EvidenceOnChainReceipt second = gateway.queryEvidenceWithTx(100L, 1, HASH);
            assertNull(second.getTxHash());
            verify(client, times(2)).getBlockNumber();
            verify(client, times(10)).getBlockByNumber(any(), anyBoolean());
        }
    }

    @Test
    @DisplayName("链上不存在该存证时恢复路径不扫区块")
    void recoveryForMissingEvidenceDoesNotScan() throws Exception {
        MedicalEvidence contract = mock(MedicalEvidence.class);
        when(contract.getEvidence(any(), any(), anyString()))
                .thenReturn(new Tuple8<>(BigInteger.ZERO, BigInteger.ZERO, "", "", "", "", BigInteger.ZERO, Boolean.FALSE));
        try (MockedStatic<MedicalEvidence> ms = mockStatic(MedicalEvidence.class)) {
            ms.when(() -> MedicalEvidence.load(anyString(), any(), any())).thenReturn(contract);
            EvidenceOnChainReceipt out = gateway.queryEvidenceWithTx(100L, 1, HASH);
            assertEquals("NOT_FOUND", out.getStatus());
            verify(client, never()).getBlockNumber();
            verify(client, never()).getBlockByNumber(any(), anyBoolean());
        }
    }

    @Test
    @DisplayName("默认回扫窗口为正数：配置缺省值不会被误设为 0 导致什么都不扫")
    void defaultRecoveryWindowIsPositive() throws Exception {
        FiscoBlockchainEvidenceGateway fresh = new FiscoBlockchainEvidenceGateway();
        Field f = FiscoBlockchainEvidenceGateway.class.getDeclaredField("txRecoveryMaxBlocks");
        f.setAccessible(true);
        long v = f.getLong(fresh);
        assertTrue(v > 0, "default window must be positive");
    }

    @Test
    @DisplayName("#127：日志缺完整 topic 三元组（topics<4）不命中；完整 topic 签名/三元组 + 地址 + data contentHash 才命中")
    void incompleteOrWrongTopicsNeverMatch() throws Exception {
        Map<Long, String> txs = new HashMap<>();
        txs.put(98L, "0xtx98");
        stubChain(100L, txs, "0xtx98", 98L, false);
        MedicalEvidence contract = mock(MedicalEvidence.class);
        when(contract.getEvidence(any(), any(), anyString())).thenReturn(existingEvidence());
        try (MockedStatic<MedicalEvidence> ms = mockStatic(MedicalEvidence.class)) {
            ms.when(() -> MedicalEvidence.load(anyString(), any(), any())).thenReturn(contract);
            assertNull(gateway.queryEvidenceWithTx(100L, 1, HASH).getTxHash(),
                    "缺少 topic[2]/topic[3]/topic[0] 完整布局的日志不得当作原始存证交易");
        }
    }

    @Test
    @DisplayName("链上客户端缺失时抛出普通配置异常，不再冒出 Spring 的 BeanCreationException")
    void missingClientFailsAsOrdinaryException() {
        // Client 已不在 Spring 容器里注册，节点离线时这里必须是网关自己的失败，
        // 否则验真接口会把 "Error creating bean with name 'client'" 原样回给前端。
        FiscoBlockchainEvidenceGateway bare = new FiscoBlockchainEvidenceGateway();

        Exception ex = assertThrows(Exception.class, bare::requireChainClient);

        assertFalse(ex instanceof org.springframework.beans.factory.BeanCreationException,
                "链不可用不能表现为 Spring 装配失败: " + ex);
        assertTrue(ex.getMessage().contains("FISCO 配置缺失"), "实际: " + ex.getMessage());
    }
}
