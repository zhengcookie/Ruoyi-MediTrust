package com.ruoyi.system.service.impl;

import org.fisco.bcos.sdk.BcosSDK;
import org.fisco.bcos.sdk.client.Client;
import org.fisco.bcos.sdk.config.ConfigOption;
import org.fisco.bcos.sdk.crypto.CryptoSuite;
import org.fisco.bcos.sdk.crypto.keypair.CryptoKeyPair;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedConstruction;

import javax.annotation.PreDestroy;
import java.lang.annotation.Annotation;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** #121：SDK 是进程级资源，失败的建连与正常关闭都必须显式释放。 */
class FiscoSdkLifecycleTest {

    private static void set(Object target, String name, Object value) throws Exception {
        Field f = target.getClass().getDeclaredField(name);
        f.setAccessible(true);
        f.set(target, value);
    }

    private static Object get(Object target, String name) throws Exception {
        Field f = target.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.get(target);
    }

    private static FiscoBlockchainEvidenceGateway gatewayWithConfig() throws Exception {
        FiscoBlockchainEvidenceGateway gateway = new FiscoBlockchainEvidenceGateway();
        set(gateway, "configOption", mock(ConfigOption.class));
        return gateway;
    }

    @Test
    @DisplayName("SDK 已创建但建连中途失败时立即 stopAll，且不发布半初始化客户端")
    void stopsSdkWhenClientAcquisitionFails() throws Exception {
        FiscoBlockchainEvidenceGateway gateway = gatewayWithConfig();
        try (MockedConstruction<BcosSDK> mocked = mockConstruction(BcosSDK.class,
                (sdk, context) -> when(sdk.getClient(1)).thenThrow(new RuntimeException("connect failed")))) {
            RuntimeException ex = assertThrows(RuntimeException.class, gateway::requireChainClient);
            assertEquals("connect failed", ex.getMessage());
            assertEquals(1, mocked.constructed().size());
            verify(mocked.constructed().get(0)).stopAll();
            assertNull(get(gateway, "client"));
            assertNull(get(gateway, "cryptoKeyPair"));
            assertNull(get(gateway, "sdk"));
        }
    }

    @Test
    @DisplayName("默认群组成功建连后复用 SDK；Bean 销毁显式 stopAll 且不再重建连接")
    void destroyStopsDefaultSdkOnceAndPreventsReopen() throws Exception {
        FiscoBlockchainEvidenceGateway gateway = gatewayWithConfig();
        Client client = mock(Client.class);
        CryptoSuite suite = mock(CryptoSuite.class);
        CryptoKeyPair keyPair = mock(CryptoKeyPair.class);
        when(client.getCryptoSuite()).thenReturn(suite);
        when(suite.getCryptoKeyPair()).thenReturn(keyPair);
        try (MockedConstruction<BcosSDK> mocked = mockConstruction(BcosSDK.class,
                (sdk, context) -> when(sdk.getClient(1)).thenReturn(client))) {
            assertSame(client, gateway.requireChainClient());
            assertSame(client, gateway.requireChainClient());
            assertEquals(1, mocked.constructed().size());
            BcosSDK sdk = mocked.constructed().get(0);
            verify(sdk, never()).stopAll();

            Method destroy = FiscoBlockchainEvidenceGateway.class.getDeclaredMethod("destroy");
            assertTrue(destroy.isAnnotationPresent(PreDestroy.class));
            gateway.destroy();
            gateway.destroy();
            verify(sdk, times(1)).stopAll();
            assertNull(get(gateway, "client"));
            assertNull(get(gateway, "sdk"));
            assertThrows(IllegalStateException.class, gateway::requireChainClient);
            assertEquals(1, mocked.constructed().size(), "销毁后不得再新建 SDK/线程");
        }
    }

    @Test
    @DisplayName("非默认群组 SDK 建连失败立即回收；成功时缓存并在销毁时关闭")
    void groupSdkLifecycleStopsOnFailureAndDestroy() throws Exception {
        FiscoBlockchainEvidenceGateway gateway = gatewayWithConfig();
        Client groupClient = mock(Client.class);
        CryptoSuite suite = mock(CryptoSuite.class);
        CryptoKeyPair keyPair = mock(CryptoKeyPair.class);
        when(groupClient.getCryptoSuite()).thenReturn(suite);
        when(suite.getCryptoKeyPair()).thenReturn(keyPair);
        com.ruoyi.system.contract.MedicalEvidence contract = mock(com.ruoyi.system.contract.MedicalEvidence.class);
        when(contract.getEvidence(any(), any(), anyString())).thenReturn(new org.fisco.bcos.sdk.abi.datatypes.generated.tuples.generated.Tuple8<>(
                java.math.BigInteger.ZERO, java.math.BigInteger.ZERO, "", "", "", "", java.math.BigInteger.ZERO, Boolean.FALSE));
        try (MockedConstruction<BcosSDK> mocked = mockConstruction(BcosSDK.class,
                (sdk, context) -> when(sdk.getClient(2)).thenReturn(groupClient));
             org.mockito.MockedStatic<com.ruoyi.system.contract.MedicalEvidence> ms =
                     mockStatic(com.ruoyi.system.contract.MedicalEvidence.class)) {
            ms.when(() -> com.ruoyi.system.contract.MedicalEvidence.load(anyString(), any(), any())).thenReturn(contract);
            String addr = "0x2222222222222222222222222222222222222222";
            assertEquals("NOT_FOUND", gateway.queryEvidenceAt(2, addr, 1L, 1, "h").getStatus());
            assertEquals("NOT_FOUND", gateway.queryEvidenceAt(2, addr, 1L, 1, "h").getStatus());
            assertEquals(1, mocked.constructed().size(), "同一群组只建一个 SDK");
            BcosSDK sdk = mocked.constructed().get(0);
            verify(sdk, never()).stopAll();
            gateway.destroy();
            verify(sdk, times(1)).stopAll();
            assertThrows(IllegalStateException.class, () -> gateway.queryEvidenceAt(2, addr, 1L, 1, "h"));
        }
    }

    @Test
    @DisplayName("非默认群组 SDK 建连失败立即回收")
    void groupSdkIsStoppedWhenClientAcquisitionFails() throws Exception {
        FiscoBlockchainEvidenceGateway gateway = gatewayWithConfig();
        try (MockedConstruction<BcosSDK> mocked = mockConstruction(BcosSDK.class,
                (sdk, context) -> when(sdk.getClient(2)).thenThrow(new RuntimeException("group down")))) {
            String addr = "0x2222222222222222222222222222222222222222";
            RuntimeException ex = assertThrows(RuntimeException.class, () -> gateway.queryEvidenceAt(2, addr, 1L, 1, "h"));
            assertEquals("group down", ex.getMessage());
            verify(mocked.constructed().get(0)).stopAll();
        }
    }
}
