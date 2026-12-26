package com.ruoyi.system.service.impl;

import com.ruoyi.system.service.blockchain.EvidenceOnChainReceipt;
import com.ruoyi.system.service.blockchain.EvidenceStoreCommand;
import org.fisco.bcos.sdk.abi.FunctionEncoder;
import org.fisco.bcos.sdk.abi.datatypes.Function;
import org.fisco.bcos.sdk.abi.datatypes.Type;
import org.fisco.bcos.sdk.abi.datatypes.Utf8String;
import org.fisco.bcos.sdk.abi.datatypes.generated.Uint256;
import org.fisco.bcos.sdk.client.Client;
import org.fisco.bcos.sdk.crypto.CryptoSuite;
import org.fisco.bcos.sdk.crypto.keypair.CryptoKeyPair;
import org.fisco.bcos.sdk.model.NodeVersion;
import org.fisco.bcos.sdk.model.TransactionReceipt;
import org.fisco.bcos.sdk.transaction.codec.encode.TransactionEncoderService;
import org.fisco.bcos.sdk.transaction.model.gas.DefaultGasProvider;
import org.fisco.bcos.sdk.transaction.model.po.RawTransaction;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * #126 小验证：SDK 2.9.1 本地预签名能否预算出与节点口径一致的 txHash（真实 ECDSA 密钥 + SDK 编码器，不连节点）。
 * 同时验证网关先调用 pending_tx_hash 观察者、再原样广播同一份已签交易，且发送前后哈希不变。
 */
class Issue126TrackedHashTest {

    private static final String CONTRACT = "0x1234567890abcdef1234567890abcdef12345678";

    @Test
    void sdk291CanPrecomputeTxHashFromSignedBytesDeterministically() {
        CryptoSuite suite = new CryptoSuite(org.fisco.bcos.sdk.model.CryptoType.ECDSA_TYPE);
        CryptoKeyPair keyPair = suite.createKeyPair();
        String hash = "a" .repeat(64);
        EvidenceStoreCommand cmd = new EvidenceStoreCommand();
        cmd.setRecordId(7L); cmd.setVersionNo(2); cmd.setContentHash(hash);
        cmd.setDoctorSignature("sig-" + hash); cmd.setSignerPubKey("pub-" + hash);
        Function fn = new Function("storeEvidence", Arrays.<Type>asList(
                new Uint256(BigInteger.valueOf(cmd.getRecordId())), new Uint256(BigInteger.valueOf(cmd.getVersionNo())),
                new Utf8String(cmd.getContentHash()), new Utf8String(cmd.getDoctorSignature()), new Utf8String(cmd.getSignerPubKey())),
                Collections.emptyList());
        String data = new FunctionEncoder(suite).encode(fn);
        BigInteger randomId = new BigInteger(250, ThreadLocalRandom.current());
        RawTransaction raw = RawTransaction.createTransaction(randomId, DefaultGasProvider.GAS_PRICE, DefaultGasProvider.GAS_LIMIT,
                BigInteger.valueOf(501), CONTRACT, BigInteger.ZERO, data, BigInteger.ONE, BigInteger.ONE, "");
        TransactionEncoderService encoder = new TransactionEncoderService(suite);
        String signed1 = encoder.encodeAndSign(raw, keyPair);
        String predicted = org.fisco.bcos.sdk.utils.Numeric.toHexString(suite.hash(org.fisco.bcos.sdk.utils.Hex.decode(org.fisco.bcos.sdk.utils.Numeric.cleanHexPrefix(signed1))));
        // 同一份已签交易的原始字节再次解码→哈希必须完全一致（节点按收到字节计算交易哈希）。
        String recomputed = org.fisco.bcos.sdk.utils.Numeric.toHexString(suite.hash(org.fisco.bcos.sdk.utils.Hex.decode(org.fisco.bcos.sdk.utils.Numeric.cleanHexPrefix(signed1))));
        assertEquals(predicted, recomputed);
        assertTrue(predicted.matches("^0x[0-9a-fA-F]{64}$"), predicted);
        // 再次签名同一 raw（randomid 不变）必须得到同一 txHash：说明哈希只取决于发送前固定字段。
        String signed2 = encoder.encodeAndSign(raw, keyPair);
        String predicted2 = org.fisco.bcos.sdk.utils.Numeric.toHexString(suite.hash(org.fisco.bcos.sdk.utils.Hex.decode(org.fisco.bcos.sdk.utils.Numeric.cleanHexPrefix(signed2))));
        assertEquals(predicted, predicted2, "固定 randomid/blockLimit/chainId 后预签名哈希确定可复现");
        // 不同 randomid（默认 SDK 每次新建）会得到不同哈希：因此必须先签名、先记录哈希，再原样广播。
        RawTransaction other = RawTransaction.createTransaction(randomId.add(BigInteger.ONE), DefaultGasProvider.GAS_PRICE, DefaultGasProvider.GAS_LIMIT,
                BigInteger.valueOf(501), CONTRACT, BigInteger.ZERO, data, BigInteger.ONE, BigInteger.ONE, "");
        String signed3 = encoder.encodeAndSign(other, keyPair);
        String predicted3 = org.fisco.bcos.sdk.utils.Numeric.toHexString(suite.hash(org.fisco.bcos.sdk.utils.Hex.decode(org.fisco.bcos.sdk.utils.Numeric.cleanHexPrefix(signed3))));
        assertFalse(predicted3.equals(predicted), "randomid 不同则哈希不同，重签后发旧哈希会永远查不到回执");
    }

    @Test
    void gatewayNotifiesObserverWithPredictedHashBeforeBroadcastAndSendsSameSignedBytes() throws Exception {
        CryptoSuite suite = new CryptoSuite(org.fisco.bcos.sdk.model.CryptoType.ECDSA_TYPE);
        CryptoKeyPair keyPair = suite.createKeyPair();
        Client client = mock(Client.class);
        when(client.getCryptoSuite()).thenReturn(suite);
        when(client.getBlockLimit()).thenReturn(BigInteger.valueOf(501));
        when(client.getGroupId()).thenReturn(1);
        NodeVersion nv = new NodeVersion();
        NodeVersion.ClientVersion cv = new NodeVersion.ClientVersion();
        cv.setChainId("1"); cv.setVersion("2.9.1"); cv.setSupportedVersion("2.9.1");
        nv.setResult(cv);
        when(client.getClientNodeVersion()).thenReturn(nv);
        List<String> broadcast = new ArrayList<>();
        List<String> observed = new ArrayList<>();
        when(client.sendRawTransactionAndGetReceipt(anyString())).thenAnswer(inv -> {
            String signedData = inv.getArgument(0);
            broadcast.add(signedData);
            TransactionReceipt r = new TransactionReceipt();
            r.setTransactionHash(observed.get(0));
            r.setBlockNumber("12"); r.setStatus("0x0");
            return r;
        });
        FiscoBlockchainEvidenceGateway real = new FiscoBlockchainEvidenceGateway();
        set(real, "client", client); set(real, "cryptoKeyPair", keyPair); set(real, "evidenceContractAddress", CONTRACT);
        EvidenceStoreCommand cmd = new EvidenceStoreCommand();
        cmd.setRecordId(9L); cmd.setVersionNo(1); cmd.setContentHash("b".repeat(64)); cmd.setDoctorSignature("sig"); cmd.setSignerPubKey("pub");
        EvidenceOnChainReceipt out = real.storeEvidenceTrackingPendingHash(1, CONTRACT, cmd, h -> {
            assertTrue(broadcast.isEmpty(), "观察者持久化 pending_tx_hash 必须发生在任何广播之前");
            observed.add(h);
        });
        assertEquals(1, broadcast.size(), "只广播一次");
        assertEquals(1, observed.size());
        String actualHash = org.fisco.bcos.sdk.utils.Numeric.toHexString(suite.hash(org.fisco.bcos.sdk.utils.Hex.decode(org.fisco.bcos.sdk.utils.Numeric.cleanHexPrefix(broadcast.get(0)))));
        assertEquals(observed.get(0), actualHash, "观察者拿到的预算哈希必须等于实际广播交易字节的 keccak 哈希");
        assertEquals(observed.get(0), out.getTxHash());
        assertEquals("EVIDENCED", out.getStatus());
        verify(client).sendRawTransactionAndGetReceipt(anyString());
    }

    private static void set(FiscoBlockchainEvidenceGateway gateway, String name, Object value) throws Exception {
        Field f = FiscoBlockchainEvidenceGateway.class.getDeclaredField(name);
        f.setAccessible(true);
        f.set(gateway, value);
    }
}
