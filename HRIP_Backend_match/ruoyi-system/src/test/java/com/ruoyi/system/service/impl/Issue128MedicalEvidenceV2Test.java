package com.ruoyi.system.service.impl;

import com.ruoyi.system.contract.MedicalEvidence;
import com.ruoyi.system.contract.MedicalEvidenceV2;
import org.fisco.bcos.sdk.BcosSDK;
import org.fisco.bcos.sdk.abi.EventEncoder;
import org.fisco.bcos.sdk.abi.datatypes.Function;
import org.fisco.bcos.sdk.abi.FunctionReturnDecoder;
import org.fisco.bcos.sdk.abi.TypeReference;
import org.fisco.bcos.sdk.abi.datatypes.Address;
import org.fisco.bcos.sdk.abi.datatypes.Type;
import org.fisco.bcos.sdk.abi.datatypes.Utf8String;
import org.fisco.bcos.sdk.abi.datatypes.generated.tuples.generated.Tuple2;
import org.fisco.bcos.sdk.abi.datatypes.generated.tuples.generated.Tuple8;
import org.fisco.bcos.sdk.client.Client;
import org.fisco.bcos.sdk.client.protocol.response.Code;
import org.fisco.bcos.sdk.config.ConfigOption;
import org.fisco.bcos.sdk.config.model.ConfigProperty;
import org.fisco.bcos.sdk.crypto.CryptoSuite;
import org.fisco.bcos.sdk.crypto.keypair.CryptoKeyPair;
import org.fisco.bcos.sdk.model.CryptoType;
import org.fisco.bcos.sdk.model.TransactionReceipt;
import org.fisco.bcos.sdk.transaction.codec.decode.RevertMessageParser;
import org.fisco.bcos.sdk.utils.Numeric;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * T10 / #128 真实 FISCO 测试链验收测试：通过 Java 封装类真实部署 MedicalEvidenceV2 并逐项验证 7 条验收判据。
 *
 * <p>显式开启（不污染日常离线单测）：
 * <pre>mvn -pl ruoyi-system test -Dtest=Issue128MedicalEvidenceV2Test -Dmeditrust.v2.chain.test=true</pre>
 * 可选参数：-Dfisco.test.peers=127.0.0.1:20200 -Dfisco.test.certPath=secrets/fisco/conf -Dfisco.test.groupId=1
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@EnabledIfSystemProperty(named = "meditrust.v2.chain.test", matches = "true")
@DisplayName("#128 MedicalEvidenceV2 真实测试链验收")
class Issue128MedicalEvidenceV2Test {

    private static BcosSDK sdk;
    private static Client client;
    private static CryptoSuite cryptoSuite;
    private static MedicalEvidenceV2 ownerContract;
    private static MedicalEvidenceV2 submitterContract;
    private static CryptoKeyPair ownerKey;
    private static CryptoKeyPair submitterKey;
    private static CryptoKeyPair outsiderKey;

    private static final String PUB_KEY_A = "04aabbccddeeff00112233445566778899" + repeat("ab", 48);
    private static final String PUB_KEY_B = "04ffeeddccbbaa00112233445566778899" + repeat("cd", 48);
    private static final String HASH_A = repeat("a1", 32);
    private static final String HASH_B = repeat("b2", 32);
    private static final String HASH_C = repeat("c3", 32);

    @BeforeAll
    static void deployV2OnTestChain() throws Exception {
        String peers = System.getProperty("fisco.test.peers", "127.0.0.1:20200");
        String certPath = System.getProperty("fisco.test.certPath", defaultCertPath());
        int groupId = Integer.getInteger("fisco.test.groupId", 1);

        assertTrue(MedicalEvidenceV2.BINARY != null && MedicalEvidenceV2.BINARY.length() > 1000,
                "验收7：MedicalEvidenceV2.BINARY 必须非空，不能是空壳封装");

        ConfigProperty property = new ConfigProperty();
        Map<String, Object> cryptoMaterial = new HashMap<>();
        cryptoMaterial.put("certPath", certPath);
        property.setCryptoMaterial(cryptoMaterial);
        Map<String, Object> network = new HashMap<>();
        network.put("peers", Arrays.asList(peers.split(",")));
        property.setNetwork(network);

        sdk = new BcosSDK(new ConfigOption(property));
        client = sdk.getClient(groupId);
        cryptoSuite = new CryptoSuite(CryptoType.ECDSA_TYPE);
        ownerKey = cryptoSuite.createKeyPair();
        submitterKey = cryptoSuite.createKeyPair();
        outsiderKey = cryptoSuite.createKeyPair();

        // 验收7：通过 Java 封装类 deploy 在测试链真实部署，并校验节点上确有非空运行字节码
        ownerContract = MedicalEvidenceV2.deploy(client, ownerKey);
        assertNotNull(ownerContract.getContractAddress());
        Code code = client.getCode(ownerContract.getContractAddress());
        assertTrue(code.getCode() != null && code.getCode().replace("0x", "").length() > 1000,
                "测试链上必须存在真实部署的非空合约代码");

        assertOk(ownerContract.registerDoctorKey(PUB_KEY_A));
        assertOk(ownerContract.addSubmitter(submitterKey.getAddress()));
        submitterContract = MedicalEvidenceV2.load(ownerContract.getContractAddress(), client, submitterKey);
    }

    @AfterAll
    static void stopSdk() {
        if (sdk != null) {
            sdk.stopAll();
        }
    }

    private static String defaultCertPath() {
        Path dir = Paths.get("").toAbsolutePath().normalize();
        for (int i = 0; i < 4 && dir != null; i++, dir = dir.getParent()) {
            Path direct = dir.resolve(Paths.get("secrets", "fisco", "conf"));
            if (Files.exists(direct.resolve("ca.crt"))) {
                return direct.toString();
            }
            Path nested = dir.resolve(Paths.get("HRIP_Backend_match", "secrets", "fisco", "conf"));
            if (Files.exists(nested.resolve("ca.crt"))) {
                return nested.toString();
            }
        }
        throw new IllegalStateException("找不到 secrets/fisco/conf 证书目录，请通过 -Dfisco.test.certPath 指定");
    }

    private static String repeat(String unit, int times) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < times; i++) {
            sb.append(unit);
        }
        return sb.toString();
    }

    private static String normalizeHex(String status) {
        if (status == null) return null;
        return status.startsWith("0x") ? status.toLowerCase() : "0x" + status.toLowerCase();
    }

    private static void assertOk(TransactionReceipt receipt) {
        assertEquals("0x0", normalizeHex(receipt.getStatus()),
                "交易应成功，实际 status=" + receipt.getStatus() + " revert=" + revertReason(receipt));
    }

    private static String revertReason(TransactionReceipt receipt) {
        Tuple2<Boolean, String> resolved = RevertMessageParser.tryResolveRevertMessage(receipt);
        if (resolved != null && Boolean.TRUE.equals(resolved.getValue1())) {
            return resolved.getValue2();
        }
        return receipt.getMessage() != null ? receipt.getMessage() : String.valueOf(receipt.getOutput());
    }

    private static TransactionReceipt assertReverts(TransactionReceipt receipt, String expectedReasonPart) {
        assertFalse("0x0".equals(normalizeHex(receipt.getStatus())),
                "预期交易 revert（" + expectedReasonPart + "），但交易成功了");
        String reason = revertReason(receipt);
        assertTrue(reason != null && reason.contains(expectedReasonPart),
                "预期 revert 原因包含 [" + expectedReasonPart + "]，实际为: " + reason);
        return receipt;
    }

    private static String shortAddr(String address) {
        return Numeric.cleanHexPrefix(address).toLowerCase();
    }

    private static String expectedEventTopic0() {
        return new EventEncoder(new CryptoSuite(CryptoType.ECDSA_TYPE))
                .buildEventSignature("EvidenceStored(bytes32,uint256,uint256,string,address)");
    }

    @Test
    @Order(1)
    @DisplayName("判据1：getEvidence 8 元组返回顺序/类型与 V1 一致，EvidenceStored 事件 indexed 布局与 V1 一致")
    void criterion1_readAbiAndEventMatchV1() throws Exception {
        assertOk(submitterContract.storeEvidence(BigInteger.valueOf(101), BigInteger.ONE, HASH_A, "sig-v1", PUB_KEY_A));

        // 用 V1 的 Java wrapper 直接按 V1 ABI load V2 地址读取，验证 V1 读取接口零改动兼容
        MedicalEvidence v1Reader = MedicalEvidence.load(ownerContract.getContractAddress(), client, ownerKey);
        Tuple8<BigInteger, BigInteger, String, String, String, String, BigInteger, Boolean> v1Tuple =
                v1Reader.getEvidence(BigInteger.valueOf(101), BigInteger.ONE, HASH_A);
        Tuple8<BigInteger, BigInteger, String, String, String, String, BigInteger, Boolean> v2Tuple =
                ownerContract.getEvidence(BigInteger.valueOf(101), BigInteger.ONE, HASH_A);

        assertEquals(v2Tuple.getValue1(), v1Tuple.getValue1());
        assertEquals(v2Tuple.getValue2(), v1Tuple.getValue2());
        assertEquals(v2Tuple.getValue3(), v1Tuple.getValue3());
        assertEquals(v2Tuple.getValue4(), v1Tuple.getValue4());
        assertEquals(v2Tuple.getValue5(), v1Tuple.getValue5());
        assertEquals(v2Tuple.getValue6(), v1Tuple.getValue6());
        assertEquals(v2Tuple.getValue7(), v1Tuple.getValue7());
        assertEquals(v2Tuple.getValue8(), v1Tuple.getValue8());

        assertEquals(BigInteger.valueOf(101), v1Tuple.getValue1());
        assertEquals(BigInteger.ONE, v1Tuple.getValue2());
        assertEquals(HASH_A, v1Tuple.getValue3());
        assertEquals("sig-v1", v1Tuple.getValue4());
        assertEquals(PUB_KEY_A, v1Tuple.getValue5());
        assertEquals(shortAddr(submitterKey.getAddress()), shortAddr(v1Tuple.getValue6()));
        assertTrue(v1Tuple.getValue7().longValue() > 0);
        assertTrue(v1Tuple.getValue8());
        assertTrue(v1Reader.hasEvidence(BigInteger.valueOf(101), BigInteger.ONE, HASH_A));
        assertArrayEquals(ownerContract.evidenceKey(BigInteger.valueOf(101), BigInteger.ONE, HASH_A),
                ownerContract.getVersionPrimaryHashKey(BigInteger.valueOf(101), BigInteger.ONE));

        TransactionReceipt storeReceipt = submitterContract.storeEvidence(
                BigInteger.valueOf(102), BigInteger.valueOf(2), HASH_B, "sig-event", PUB_KEY_A);
        assertOk(storeReceipt);
        assertFalse(storeReceipt.getLogs().isEmpty(), "应产生 EvidenceStored 事件日志");
        TransactionReceipt.Logs log = findEvidenceStoredLog(storeReceipt);

        assertEquals(4, log.getTopics().size(), "EvidenceStored 应有 1 个 topic0 + 3 个 indexed topic（与 V1 一致）");
        assertEquals(shortAddr(expectedEventTopic0()), shortAddr(log.getTopics().get(0)));

        Function eventFunction = new Function("", Arrays.<Type>asList(),
                Arrays.<TypeReference<?>>asList(new TypeReference<Utf8String>() {}, new TypeReference<Address>() {}));
        List<Type> decodedData = FunctionReturnDecoder.decode(log.getData(), eventFunction.getOutputParameters());
        assertEquals(HASH_B, decodedData.get(0).getValue());
        assertEquals(shortAddr(submitterKey.getAddress()), shortAddr(String.valueOf(decodedData.get(1).getValue())));

        List<MedicalEvidenceV2.EvidenceStoredEventResponse> events = ownerContract.getEvidenceStoredEvents(storeReceipt);
        assertEquals(1, events.size());
        assertEquals(HASH_B, events.get(0).contentHash);
        assertEquals(shortAddr(submitterKey.getAddress()), shortAddr(events.get(0).submitter));
    }

    private static TransactionReceipt.Logs findEvidenceStoredLog(TransactionReceipt receipt) {
        for (TransactionReceipt.Logs log : receipt.getLogs()) {
            if (!log.getTopics().isEmpty() && Numeric.cleanHexPrefix(log.getTopics().get(0))
                    .equalsIgnoreCase(Numeric.cleanHexPrefix(expectedEventTopic0()))) {
                return log;
            }
        }
        throw new AssertionError("未找到 EvidenceStored 事件日志，logs=" + receipt.getLogs().size());
    }

    @Test
    @Order(2)
    @DisplayName("判据2：非白名单写入被拒；未登记/已吊销公钥写入被拒，吊销前旧记录仍可读且事件可回放")
    void criterion2_whitelistAndDoctorKeyLifecycle() throws Exception {
        // 未在白名单的账户（即使公钥已登记也不允许写）
        assertOk(ownerContract.registerDoctorKey(PUB_KEY_B));
        MedicalEvidenceV2 outsiderContract = MedicalEvidenceV2.load(
                ownerContract.getContractAddress(), client, outsiderKey);
        assertReverts(outsiderContract.storeEvidence(
                BigInteger.valueOf(201), BigInteger.ONE, HASH_A, "sig-out", PUB_KEY_B), "submitter not allowed");

        // 白名单内但公钥未登记
        String unregisteredPubKey = "04" + repeat("12", 32);
        assertFalse(ownerContract.isDoctorKeyRegistered(unregisteredPubKey));
        assertReverts(submitterContract.storeEvidence(
                BigInteger.valueOf(202), BigInteger.ONE, HASH_A, "sig-unreg", unregisteredPubKey),
                "signerPubKey not registered");

        // 公钥登记后可写入，随后吊销
        assertOk(ownerContract.registerDoctorKey(PUB_KEY_B));
        assertTrue(ownerContract.isDoctorKeyRegistered(PUB_KEY_B));
        TransactionReceipt firstWrite = submitterContract.storeEvidence(
                BigInteger.valueOf(203), BigInteger.ONE, HASH_A, "sig-before-revoke", PUB_KEY_B);
        assertOk(firstWrite);
        assertEquals(1, ownerContract.getDoctorKeyRevokedEvents(ownerContract.revokeDoctorKey(PUB_KEY_B)).size());
        assertFalse(ownerContract.isDoctorKeyRegistered(PUB_KEY_B));

        // 吊销后新写入被拒
        assertReverts(submitterContract.storeEvidence(
                BigInteger.valueOf(204), BigInteger.ONE, HASH_A, "sig-after-revoke", PUB_KEY_B),
                "signerPubKey not registered");

        // 吊销前已写入的记录仍能通过 getEvidence 读到，原存证事件回放依然完整
        Tuple8<BigInteger, BigInteger, String, String, String, String, BigInteger, Boolean> history =
                ownerContract.getEvidence(BigInteger.valueOf(203), BigInteger.ONE, HASH_A);
        assertTrue(history.getValue8(), "吊销公钥不得影响历史已存证记录可读性");
        assertEquals("sig-before-revoke", history.getValue4());
        assertEquals(PUB_KEY_B, history.getValue5());
        assertEquals(1, ownerContract.getEvidenceStoredEvents(firstWrite).size());

        // 移出提交账户白名单后立即失去写入权
        assertOk(ownerContract.removeSubmitter(submitterKey.getAddress()));
        assertFalse(ownerContract.submitters(submitterKey.getAddress()));
        assertReverts(submitterContract.storeEvidence(
                BigInteger.valueOf(205), BigInteger.ONE, HASH_A, "sig-removed", PUB_KEY_A),
                "submitter not allowed");
        assertOk(ownerContract.addSubmitter(submitterKey.getAddress()));
        assertTrue(ownerContract.submitters(submitterKey.getAddress()));
    }

    @Test
    @Order(3)
    @DisplayName("判据3：非64位hex哈希/空签名/超长签名/空公钥/超长公钥/0病历号/0版本号均被拒")
    void criterion3_inputFormatValidation() throws Exception {
        BigInteger r = BigInteger.valueOf(301);
        assertReverts(submitterContract.storeEvidence(r, BigInteger.ONE, "", "sig", PUB_KEY_A), "invalid contentHash");
        assertReverts(submitterContract.storeEvidence(r, BigInteger.ONE, "abc123", "sig", PUB_KEY_A), "invalid contentHash");
        assertReverts(submitterContract.storeEvidence(r, BigInteger.ONE, repeat("z", 64), "sig", PUB_KEY_A), "invalid contentHash");
        assertReverts(submitterContract.storeEvidence(r, BigInteger.ONE, HASH_A + "a1", "sig", PUB_KEY_A), "invalid contentHash");
        assertOk(submitterContract.storeEvidence(r, BigInteger.ONE, HASH_A.toUpperCase(), "sig-upper-hex", PUB_KEY_A));

        assertReverts(submitterContract.storeEvidence(r, BigInteger.valueOf(2), HASH_A, "", PUB_KEY_A), "invalid doctorSignature");
        assertReverts(submitterContract.storeEvidence(r, BigInteger.valueOf(2), HASH_A, repeat("s", 513), PUB_KEY_A), "invalid doctorSignature");

        assertReverts(submitterContract.storeEvidence(r, BigInteger.valueOf(3), HASH_A, "sig", ""), "invalid signerPubKey");
        assertReverts(submitterContract.storeEvidence(r, BigInteger.valueOf(3), HASH_A, "sig", repeat("p", 257)), "invalid signerPubKey");

        assertReverts(submitterContract.storeEvidence(BigInteger.ZERO, BigInteger.ONE, HASH_A, "sig", PUB_KEY_A), "recordId required");
        assertReverts(submitterContract.storeEvidence(r, BigInteger.ZERO, HASH_A, "sig", PUB_KEY_A), "versionNo required");
    }

    @Test
    @Order(4)
    @DisplayName("判据4：同(recordId,versionNo)不同哈希被拒、同key不同签名或公钥被拒、完全相同重复提交幂等")
    void criterion4_antiForkAndStrictIdempotency() throws Exception {
        BigInteger recordId = BigInteger.valueOf(401);
        assertOk(submitterContract.storeEvidence(recordId, BigInteger.ONE, HASH_A, "sig-first", PUB_KEY_A));

        // 同 (recordId, versionNo) 不同 contentHash -> revert
        assertReverts(submitterContract.storeEvidence(recordId, BigInteger.ONE, HASH_B, "sig-first", PUB_KEY_A),
                "version hash conflict");

        // 同 evidenceKey 但签名不同 -> revert
        assertReverts(submitterContract.storeEvidence(recordId, BigInteger.ONE, HASH_A, "sig-other", PUB_KEY_A),
                "doctorSignature mismatch");

        // 同 evidenceKey 但公钥不同（公钥已登记以保证走到幂等比对分支） -> revert
        assertOk(ownerContract.registerDoctorKey(PUB_KEY_B));
        assertReverts(submitterContract.storeEvidence(recordId, BigInteger.ONE, HASH_A, "sig-first", PUB_KEY_B),
                "signerPubKey mismatch");

        // 完全相同的重复提交 -> 成功且幂等：不产生第二条 EvidenceStored 事件、版本列表不增长、主哈希键不变
        TransactionReceipt duplicate = submitterContract.storeEvidence(recordId, BigInteger.ONE, HASH_A, "sig-first", PUB_KEY_A);
        assertOk(duplicate);
        assertEquals(0, ownerContract.getEvidenceStoredEvents(duplicate).size(),
                "幂等重复提交不应重复发出 EvidenceStored 事件");
        assertEquals(BigInteger.ONE, ownerContract.getRecordVersionCount(recordId));
        assertArrayEquals(ownerContract.evidenceKey(recordId, BigInteger.ONE, HASH_A),
                ownerContract.getVersionPrimaryHashKey(recordId, BigInteger.ONE));
    }

    @Test
    @Order(5)
    @DisplayName("判据5：非owner调管理函数被拒、两步所有权转移生效、pause禁写不影响读")
    void criterion5_ownerTwoStepAndPause() throws Exception {
        // 用非 owner 账户包装同一个合约地址，调用所有管理函数均应被 onlyOwner 拒绝
        CryptoKeyPair nonOwnerKey = cryptoSuite.createKeyPair();
        MedicalEvidenceV2 thirdParty = MedicalEvidenceV2.load(ownerContract.getContractAddress(), client, outsiderKey);
        MedicalEvidenceV2 nonOwner = MedicalEvidenceV2.load(ownerContract.getContractAddress(), client, nonOwnerKey);
        assertReverts(nonOwner.addSubmitter(nonOwnerKey.getAddress()), "only owner");
        assertReverts(nonOwner.removeSubmitter(submitterKey.getAddress()), "only owner");
        assertReverts(nonOwner.registerDoctorKey("04" + repeat("34", 32)), "only owner");
        assertReverts(nonOwner.revokeDoctorKey(PUB_KEY_A), "only owner");
        assertReverts(nonOwner.pause(), "only owner");
        assertReverts(nonOwner.unpause(), "only owner");
        assertReverts(nonOwner.transferOwnership(nonOwnerKey.getAddress()), "only owner");

        // pause：owner 写入后禁写（包括白名单 submitter），读取不受影响；unpause 后恢复写入
        assertOk(ownerContract.pause());
        assertTrue(ownerContract.paused());
        assertReverts(submitterContract.storeEvidence(
                BigInteger.valueOf(501), BigInteger.ONE, HASH_C, "sig-paused", PUB_KEY_A), "contract paused");
        assertTrue(ownerContract.hasEvidence(BigInteger.valueOf(101), BigInteger.ONE, HASH_A), "pause 不得影响读");
        assertEquals(HASH_A, ownerContract.getEvidence(BigInteger.valueOf(101), BigInteger.ONE, HASH_A).getValue3());
        assertOk(ownerContract.unpause());
        assertFalse(ownerContract.paused());
        assertOk(submitterContract.storeEvidence(BigInteger.valueOf(501), BigInteger.ONE, HASH_C, "sig-unpaused", PUB_KEY_A));

        // 两步所有权转移：transferOwnership 只设 pendingOwner；原 owner 仍掌权；新 owner acceptOwnership 后才换主
        MedicalEvidenceV2 candidate = MedicalEvidenceV2.load(ownerContract.getContractAddress(), client, nonOwnerKey);
        assertOk(ownerContract.transferOwnership(nonOwnerKey.getAddress()));
        assertEquals(shortAddr(nonOwnerKey.getAddress()), shortAddr(ownerContract.pendingOwner()));
        assertEquals(shortAddr(ownerKey.getAddress()), shortAddr(ownerContract.owner()), "accept 前原 owner 仍掌权");
        assertReverts(candidate.addSubmitter(outsiderKey.getAddress()), "only owner");
        // 非 pendingOwner 调用 acceptOwnership 应被拒
        assertReverts(thirdParty.acceptOwnership(), "only pending owner");

        assertOk(candidate.acceptOwnership());
        assertEquals(shortAddr(nonOwnerKey.getAddress()), shortAddr(ownerContract.owner()));
        assertTrue(Numeric.cleanHexPrefix(ownerContract.pendingOwner()).matches("0*"));

        // 原 owner 不再是 owner，管理调用被拒；新 owner 可管理
        assertReverts(ownerContract.pause(), "only owner");
        assertOk(candidate.addSubmitter(submitterKey.getAddress()));
        assertOk(candidate.pause());
        assertOk(candidate.unpause());

        // 非 pendingOwner 调用 acceptOwnership 被拒，然后把所有权交回原 owner 保持后续用例独立
        assertOk(candidate.transferOwnership(ownerKey.getAddress()));
        assertReverts(thirdParty.acceptOwnership(), "only pending owner");
        assertOk(ownerContract.acceptOwnership());
        assertEquals(shortAddr(ownerKey.getAddress()), shortAddr(ownerContract.owner()));
    }

    @Test
    @Order(6)
    @DisplayName("判据6：版本枚举只读视图按序返回版本号与主哈希")
    void criterion6_paginatedVersionViews() throws Exception {
        BigInteger recordId = BigInteger.valueOf(601);
        assertEquals(BigInteger.ZERO, ownerContract.getRecordVersionCount(recordId));

        assertOk(submitterContract.storeEvidence(recordId, BigInteger.valueOf(3), HASH_A, "sig-1", PUB_KEY_A));
        assertOk(submitterContract.storeEvidence(recordId, BigInteger.ONE, HASH_B, "sig-2", PUB_KEY_A));
        assertOk(submitterContract.storeEvidence(recordId, BigInteger.valueOf(7), HASH_C, "sig-3", PUB_KEY_A));

        assertEquals(BigInteger.valueOf(3), ownerContract.getRecordVersionCount(recordId));

        Tuple2<BigInteger, byte[]> v0 = ownerContract.getRecordVersionAt(recordId, BigInteger.ZERO);
        assertEquals(BigInteger.valueOf(3), v0.getValue1(), "按写入顺序第一个版本号为 3");
        assertArrayEquals(ownerContract.evidenceKey(recordId, BigInteger.valueOf(3), HASH_A), v0.getValue2());

        Tuple2<BigInteger, byte[]> v1 = ownerContract.getRecordVersionAt(recordId, BigInteger.ONE);
        assertEquals(BigInteger.ONE, v1.getValue1());
        assertArrayEquals(ownerContract.evidenceKey(recordId, BigInteger.ONE, HASH_B), v1.getValue2());

        Tuple2<BigInteger, byte[]> v2 = ownerContract.getRecordVersionAt(recordId, BigInteger.valueOf(2));
        assertEquals(BigInteger.valueOf(7), v2.getValue1());
        assertArrayEquals(ownerContract.evidenceKey(recordId, BigInteger.valueOf(7), HASH_C), v2.getValue2());

        assertArrayEquals(v0.getValue2(), ownerContract.getVersionPrimaryHashKey(recordId, BigInteger.valueOf(3)));
        assertArrayEquals(v1.getValue2(), ownerContract.getVersionPrimaryHashKey(recordId, BigInteger.ONE));
        assertArrayEquals(v2.getValue2(), ownerContract.getVersionPrimaryHashKey(recordId, BigInteger.valueOf(7)));

        // 越界索引必须 revert 且原因是 index out of range（不能是网络/SDK 异常造成的假阳性）
        Exception indexError = assertThrows(Exception.class,
                () -> ownerContract.getRecordVersionAt(recordId, BigInteger.valueOf(3)),
                "越界索引应抛异常");
        assertTrue(String.valueOf(indexError.getMessage()).contains("index out of range"),
                "越界应因 index out of range revert，实际异常: " + indexError.getMessage());

        // 有界分页切片与边界（offset/limit）
        assertRecordVersionsPage(recordId, 0, 2, new BigInteger[]{BigInteger.valueOf(3), BigInteger.ONE},
                new byte[][]{v0.getValue2(), v1.getValue2()});
        assertRecordVersionsPage(recordId, 2, 2, new BigInteger[]{BigInteger.valueOf(7)}, new byte[][]{v2.getValue2()});
        assertRecordVersionsPage(recordId, 1, 100, new BigInteger[]{BigInteger.ONE, BigInteger.valueOf(7)},
                new byte[][]{v1.getValue2(), v2.getValue2()});
        assertRecordVersionsPage(recordId, 3, 10, new BigInteger[0], new byte[0][]);
        assertRecordVersionsPage(recordId, 99, 10, new BigInteger[0], new byte[0][]);
        assertRecordVersionsPage(recordId, 0, 0, new BigInteger[0], new byte[0][]);
    }

    private static void assertRecordVersionsPage(BigInteger recordId, int offset, int limit,
                                                 BigInteger[] expectedVersions, byte[][] expectedKeys) {
        try {
            org.fisco.bcos.sdk.abi.datatypes.generated.tuples.generated.Tuple2<List<BigInteger>, List<byte[]>> page =
                    ownerContract.getRecordVersions(recordId, BigInteger.valueOf(offset), BigInteger.valueOf(limit));
            assertEquals(expectedVersions.length, page.getValue1().size(), "分页版本号数量不符");
            assertEquals(expectedKeys.length, page.getValue2().size(), "分页主哈希键数量不符");
            for (int i = 0; i < expectedVersions.length; i++) {
                assertEquals(expectedVersions[i], page.getValue1().get(i), "分页第 " + i + " 个版本号不符");
                assertArrayEquals(expectedKeys[i], page.getValue2().get(i), "分页第 " + i + " 个主哈希键不符");
            }
        } catch (Exception e) {
            throw new AssertionError("调用 getRecordVersions 分页视图失败: " + e.getMessage(), e);
        }
    }

    @Test
    @Order(7)
    @DisplayName("判据7：封装类按地址 load 后读写一致（配合 @BeforeAll 的非空 BINARY + deploy 真实上链）")
    void criterion7_loadAndWrapperBinary() throws Exception {
        MedicalEvidenceV2 reloaded = MedicalEvidenceV2.load(ownerContract.getContractAddress(), client, submitterKey);
        assertEquals(shortAddr(ownerContract.getContractAddress()), shortAddr(reloaded.getContractAddress()));
        assertTrue(reloaded.hasEvidence(BigInteger.valueOf(101), BigInteger.ONE, HASH_A));
        assertOk(reloaded.storeEvidence(BigInteger.valueOf(701), BigInteger.ONE, HASH_C, "sig-loaded", PUB_KEY_A));
        assertTrue(ownerContract.hasEvidence(BigInteger.valueOf(701), BigInteger.ONE, HASH_C));
    }
}
