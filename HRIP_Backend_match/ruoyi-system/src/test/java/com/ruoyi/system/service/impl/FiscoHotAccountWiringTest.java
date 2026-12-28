package com.ruoyi.system.service.impl;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.fisco.bcos.sdk.BcosSDK;
import org.fisco.bcos.sdk.client.Client;
import org.fisco.bcos.sdk.config.ConfigOption;
import org.fisco.bcos.sdk.crypto.CryptoSuite;
import org.fisco.bcos.sdk.crypto.keypair.CryptoKeyPair;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedConstruction;

import com.ruoyi.system.service.blockchain.HotAccountPem;

/** #129：网关只在配置了加密 PEM 时解密并注入 CryptoSuite；空口令/错口令 fail-closed 且回收 SDK。 */
class FiscoHotAccountWiringTest {

    private static final String PASSWORD = "MediTrust-HotAccount-Test-Passw0rd!";

    private static void set(Object target, String name, Object value) throws Exception {
        Field f = target.getClass().getDeclaredField(name);
        f.setAccessible(true);
        f.set(target, value);
    }

    private static FiscoBlockchainEvidenceGateway gateway(String path, String password) throws Exception {
        FiscoBlockchainEvidenceGateway gateway = new FiscoBlockchainEvidenceGateway();
        set(gateway, "configOption", mock(ConfigOption.class));
        if (path != null) {
            set(gateway, "hotAccountFilePath", path);
        }
        if (password != null) {
            set(gateway, "hotAccountPassword", password);
        }
        return gateway;
    }

    @Test
    void decryptsPasswordProtectedPemAndInjectsIntoClientCryptoSuite(@TempDir Path dir) throws Exception {
        Path pem = dir.resolve("hot-account.pem");
        CryptoKeyPair created = HotAccountPem.generateNew(pem, PASSWORD.toCharArray());
        FiscoBlockchainEvidenceGateway gateway = gateway(pem.toString(), PASSWORD);
        Client client = mock(Client.class);
        CryptoSuite suite = mock(CryptoSuite.class);
        CryptoKeyPair sdkRandom = mock(CryptoKeyPair.class);
        when(client.getCryptoSuite()).thenReturn(suite);
        when(suite.getCryptoKeyPair()).thenReturn(sdkRandom);
        try (MockedConstruction<BcosSDK> mocked = mockConstruction(BcosSDK.class,
                (sdk, context) -> when(sdk.getClient(1)).thenReturn(client))) {
            assertSame(client, gateway.requireChainClient());
            ArgumentCaptor<CryptoKeyPair> captor = ArgumentCaptor.forClass(CryptoKeyPair.class);
            verify(suite, times(1)).setCryptoKeyPair(captor.capture());
            assertEquals(created.getAddress(), captor.getValue().getAddress(), "injected key must be the new hot account");
            assertEquals(created.getHexPrivateKey(), captor.getValue().getHexPrivateKey());
            Field kpField = FiscoBlockchainEvidenceGateway.class.getDeclaredField("cryptoKeyPair");
            kpField.setAccessible(true);
            assertEquals(created.getAddress(), ((CryptoKeyPair) kpField.get(gateway)).getAddress());
            // 重复取 Client 不重复解密/注入
            gateway.requireChainClient();
            verify(suite, times(1)).setCryptoKeyPair(any());
            gateway.destroy();
        }
    }

    @Test
    void emptyPasswordFailsClosedAndStopsSdk(@TempDir Path dir) throws Exception {
        Path pem = dir.resolve("hot-account.pem");
        HotAccountPem.generateNew(pem, PASSWORD.toCharArray());
        FiscoBlockchainEvidenceGateway gateway = gateway(pem.toString(), "");
        Client client = mock(Client.class);
        CryptoSuite suite = mock(CryptoSuite.class);
        when(client.getCryptoSuite()).thenReturn(suite);
        when(suite.getCryptoKeyPair()).thenReturn(mock(CryptoKeyPair.class));
        try (MockedConstruction<BcosSDK> mocked = mockConstruction(BcosSDK.class,
                (sdk, context) -> when(sdk.getClient(1)).thenReturn(client))) {
            IllegalStateException ex = assertThrows(IllegalStateException.class, gateway::requireChainClient);
            assertTrue(ex.getMessage().contains("FISCO_ACCOUNT_PASSWORD"), ex.getMessage());
            verify(suite, never()).setCryptoKeyPair(any());
            verify(mocked.constructed().get(0)).stopAll();
            Field clientField = FiscoBlockchainEvidenceGateway.class.getDeclaredField("client");
            clientField.setAccessible(true);
            assertNull(clientField.get(gateway), "failed load must not publish client");
        }
    }

    @Test
    void wrongPasswordFailsClosedAndStopsSdk(@TempDir Path dir) throws Exception {
        Path pem = dir.resolve("hot-account.pem");
        HotAccountPem.generateNew(pem, PASSWORD.toCharArray());
        FiscoBlockchainEvidenceGateway gateway = gateway(pem.toString(), "wrong-password-123");
        Client client = mock(Client.class);
        CryptoSuite suite = mock(CryptoSuite.class);
        when(client.getCryptoSuite()).thenReturn(suite);
        when(suite.getCryptoKeyPair()).thenReturn(mock(CryptoKeyPair.class));
        try (MockedConstruction<BcosSDK> mocked = mockConstruction(BcosSDK.class,
                (sdk, context) -> when(sdk.getClient(1)).thenReturn(client))) {
            IllegalStateException ex = assertThrows(IllegalStateException.class, gateway::requireChainClient);
            assertTrue(ex.getMessage().contains("热账户加载失败"), ex.getMessage());
            assertFalse(ex.getMessage().contains("wrong-password-123"));
            verify(suite, never()).setCryptoKeyPair(any());
            verify(mocked.constructed().get(0)).stopAll();
        }
    }

    @Test
    void plaintextPemIsRejectedAndNotInjected(@TempDir Path dir) throws Exception {
        Path pem = dir.resolve("plain.pem");
        Files.write(pem, ("-----BEGIN PRIVATE KEY-----\nMIGHAgEAMBMGByqGSM49AgEGCCqGSM49AwEHBG0wawIBAQQg\n-----END PRIVATE KEY-----\n")
                .getBytes(StandardCharsets.UTF_8));
        FiscoBlockchainEvidenceGateway gateway = gateway(pem.toString(), PASSWORD);
        Client client = mock(Client.class);
        CryptoSuite suite = mock(CryptoSuite.class);
        when(client.getCryptoSuite()).thenReturn(suite);
        when(suite.getCryptoKeyPair()).thenReturn(mock(CryptoKeyPair.class));
        try (MockedConstruction<BcosSDK> mocked = mockConstruction(BcosSDK.class,
                (sdk, context) -> when(sdk.getClient(1)).thenReturn(client))) {
            IllegalStateException ex = assertThrows(IllegalStateException.class, gateway::requireChainClient);
            assertTrue(ex.getMessage().contains("热账户加载失败"), ex.getMessage());
            verify(suite, never()).setCryptoKeyPair(any());
            verify(mocked.constructed().get(0)).stopAll();
        }
    }

    @Test
    void noHotAccountPathKeepsSdkKeyPairUnchanged() throws Exception {
        FiscoBlockchainEvidenceGateway gateway = gateway(null, null);
        Client client = mock(Client.class);
        CryptoSuite suite = mock(CryptoSuite.class);
        CryptoKeyPair sdkKeyPair = mock(CryptoKeyPair.class);
        when(client.getCryptoSuite()).thenReturn(suite);
        when(suite.getCryptoKeyPair()).thenReturn(sdkKeyPair);
        try (MockedConstruction<BcosSDK> mocked = mockConstruction(BcosSDK.class,
                (sdk, context) -> when(sdk.getClient(1)).thenReturn(client))) {
            assertSame(client, gateway.requireChainClient());
            verify(suite, never()).setCryptoKeyPair(any());
            gateway.destroy();
        }
    }
}
