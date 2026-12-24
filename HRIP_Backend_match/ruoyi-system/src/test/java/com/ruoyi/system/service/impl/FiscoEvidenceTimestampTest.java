package com.ruoyi.system.service.impl;

import com.ruoyi.system.contract.MedicalEvidence;
import com.ruoyi.system.service.blockchain.EvidenceOnChainReceipt;
import com.ruoyi.system.service.blockchain.EvidenceStoreCommand;
import org.fisco.bcos.sdk.client.Client;
import org.fisco.bcos.sdk.client.protocol.response.BcosBlock;
import org.fisco.bcos.sdk.crypto.keypair.CryptoKeyPair;
import org.fisco.bcos.sdk.model.TransactionReceipt;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 存证时间只取上链区块时间；查询不到时留空，绝不能用本机时间冒充链上时间。 */
class FiscoEvidenceTimestampTest {
    private static final String CONTRACT = "0x1234567890abcdef1234567890abcdef12345678";

    private Client client;
    private FiscoBlockchainEvidenceGateway gateway;

    @BeforeEach
    void setUp() throws Exception {
        client = mock(Client.class);
        gateway = new FiscoBlockchainEvidenceGateway();
        set("client", client);
        set("cryptoKeyPair", mock(CryptoKeyPair.class));
        set("evidenceContractAddress", CONTRACT);
    }

    private void set(String name, Object value) throws Exception {
        Field f = FiscoBlockchainEvidenceGateway.class.getDeclaredField(name);
        f.setAccessible(true);
        f.set(gateway, value);
    }

    private EvidenceStoreCommand command() {
        EvidenceStoreCommand cmd = new EvidenceStoreCommand();
        cmd.setRecordId(100L);
        cmd.setVersionNo(1);
        cmd.setContentHash("hash-1");
        cmd.setDoctorSignature("sig");
        cmd.setSignerPubKey("pub");
        return cmd;
    }

    private EvidenceOnChainReceipt store(TransactionReceipt receipt) throws Exception {
        MedicalEvidence contract = mock(MedicalEvidence.class);
        when(contract.storeEvidence(any(), any(), anyString(), anyString(), anyString())).thenReturn(receipt);
        try (MockedStatic<MedicalEvidence> ms = mockStatic(MedicalEvidence.class)) {
            ms.when(() -> MedicalEvidence.load(anyString(), any(), any())).thenReturn(contract);
            return gateway.storeEvidence(command());
        }
    }

    private TransactionReceipt receipt(String blockNumber) {
        TransactionReceipt receipt = new TransactionReceipt();
        receipt.setTransactionHash("0x1111111111111111111111111111111111111111111111111111111111111111");
        receipt.setBlockNumber(blockNumber);
        receipt.setStatus("0x0");
        return receipt;
    }

    private BcosBlock block(String timestamp) {
        BcosBlock block = new BcosBlock();
        BcosBlock.Block header = new BcosBlock.Block();
        header.setTimestamp(timestamp);
        block.setResult(header);
        return block;
    }

    @Test
    @DisplayName("缺失回执区块号时存证成功但时间为空，不查链也不用本机时间")
    void missingBlockNumberLeavesTimeEmpty() throws Exception {
        EvidenceOnChainReceipt out = store(receipt(null));

        assertNull(out.getEvidenceTime());
        assertEquals("EVIDENCED", out.getStatus());
        assertEquals("0x1111111111111111111111111111111111111111111111111111111111111111", out.getTxHash());
        verify(client, never()).getBlockByNumber(any(), any(boolean.class));
    }

    @Test
    @DisplayName("回执 status 为 null 时网关拒绝把交易当成存证成功")
    void nullReceiptStatusIsRejected() {
        TransactionReceipt receipt = receipt("0x64");
        receipt.setStatus(null);

        IllegalStateException error = assertThrows(IllegalStateException.class, () -> store(receipt));
        assertTrue(error.getMessage().contains("receipt status"));
        verify(client, never()).getBlockByNumber(any(), any(boolean.class));
    }

    @Test
    @DisplayName("回执 status 为空白时网关拒绝把交易当成存证成功")
    void blankReceiptStatusIsRejected() {
        TransactionReceipt receipt = receipt("0x64");
        receipt.setStatus("  ");

        IllegalStateException error = assertThrows(IllegalStateException.class, () -> store(receipt));
        assertTrue(error.getMessage().contains("receipt status"));
        verify(client, never()).getBlockByNumber(any(), any(boolean.class));
    }

    @Test
    @DisplayName("回执 status 非 0 是交易回滚，不返回成功回执也不查区块时间")
    void nonZeroReceiptStatusIsRejected() {
        TransactionReceipt receipt = receipt("0x64");
        receipt.setStatus("0x1");

        IllegalStateException error = assertThrows(IllegalStateException.class, () -> store(receipt));
        assertTrue(error.getMessage().contains("status=0x1"));
        verify(client, never()).getBlockByNumber(any(), any(boolean.class));
    }

    @Test
    @DisplayName("回执 status 为 0 时成功状态统一归一化为 EVIDENCED")
    void numericZeroStatusIsNormalized() throws Exception {
        TransactionReceipt receipt = receipt("0x64");
        receipt.setStatus("0");
        when(client.getBlockByNumber(any(), any(Boolean.class))).thenReturn(null);

        EvidenceOnChainReceipt out = store(receipt);

        assertEquals("EVIDENCED", out.getStatus());
        assertEquals("0x64", out.getBlockNumber());
    }

    @Test
    @DisplayName("区块响应为空时时间留空")
    void emptyBlockResponseLeavesTimeEmpty() throws Exception {
        when(client.getBlockByNumber(any(), any(Boolean.class))).thenReturn(null);

        EvidenceOnChainReceipt out = store(receipt("0x64"));

        assertNull(out.getEvidenceTime());
        assertEquals("0x1111111111111111111111111111111111111111111111111111111111111111", out.getTxHash());
    }

    @Test
    @DisplayName("区块时间缺失时时间留空")
    void missingBlockTimestampLeavesTimeEmpty() throws Exception {
        when(client.getBlockByNumber(any(), any(Boolean.class))).thenReturn(block(null));

        assertNull(store(receipt("100")).getEvidenceTime());
    }

    @Test
    @DisplayName("区块查询异常不阻断回执保存，时间留空")
    void blockLookupFailureLeavesTimeEmpty() throws Exception {
        when(client.getBlockByNumber(any(), any(Boolean.class))).thenThrow(new RuntimeException("node unavailable"));

        EvidenceOnChainReceipt out = store(receipt("0x64"));

        assertNull(out.getEvidenceTime());
        assertEquals("EVIDENCED", out.getStatus());
        assertEquals("0x1111111111111111111111111111111111111111111111111111111111111111", out.getTxHash());
    }

    @Test
    @DisplayName("非法时间或区块号不能被替换为本机时间")
    void malformedTimestampOrBlockNumberLeavesTimeEmpty() throws Exception {
        when(client.getBlockByNumber(any(), any(Boolean.class))).thenReturn(block("not-a-timestamp"));
        assertNull(store(receipt("0x64")).getEvidenceTime());

        assertNull(store(receipt("not-a-block")).getEvidenceTime());
    }

    @Test
    @DisplayName("合法十六进制毫秒时间换算为秒")
    void hexMillisecondsAreConvertedToSeconds() throws Exception {
        when(client.getBlockByNumber(any(), any(Boolean.class)))
                .thenReturn(block("0x" + Long.toHexString(1710000000123L)));

        EvidenceOnChainReceipt out = store(receipt("0x64"));

        assertEquals(1710000000L, out.getEvidenceTime());
        verify(client).getBlockByNumber(any(), any(Boolean.class));
    }

    @Test
    @DisplayName("已是秒的十进制区块时间原样保留")
    void secondsTimestampIsNotDivided() throws Exception {
        when(client.getBlockByNumber(any(), any(Boolean.class))).thenReturn(block("1710000001"));

        assertEquals(1710000001L, store(receipt("100")).getEvidenceTime());
    }
}