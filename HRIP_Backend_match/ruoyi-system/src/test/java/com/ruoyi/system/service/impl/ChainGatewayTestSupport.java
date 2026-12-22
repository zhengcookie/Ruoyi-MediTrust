package com.ruoyi.system.service.impl;

import org.fisco.bcos.sdk.client.Client;
import org.fisco.bcos.sdk.crypto.keypair.CryptoKeyPair;

import java.lang.reflect.Field;

/**
 * 测试装配：把 mock 的链上 {@link Client}/{@link CryptoKeyPair} 装进
 * {@link FiscoBlockchainEvidenceGateway}，再注入 {@link BlockServiceImpl}。
 *
 * <p>生产代码不再把 Client 放进 Spring 容器（节点离线时不能让容器创建失败），
 * 因此测试也不能再反射 {@code BlockServiceImpl.client}；这里改为在网关内部装配，
 * 网关见两者均非空即直接复用，不会真的去连 FISCO 节点。
 */
final class ChainGatewayTestSupport {

    private ChainGatewayTestSupport() {
    }

    static void install(BlockServiceImpl service, Client client, CryptoKeyPair keyPair) throws Exception {
        FiscoBlockchainEvidenceGateway gateway = new FiscoBlockchainEvidenceGateway();
        set(gateway, "client", client);
        set(gateway, "cryptoKeyPair", keyPair);
        set(service, "fiscoBlockchainEvidenceGateway", gateway);
    }

    private static void set(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}
