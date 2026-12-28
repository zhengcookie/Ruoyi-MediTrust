package com.ruoyi.system.ops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.lang.reflect.Field;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.fisco.bcos.sdk.BcosSDK;
import org.fisco.bcos.sdk.client.Client;
import org.fisco.bcos.sdk.config.ConfigOption;
import org.fisco.bcos.sdk.config.model.ConfigProperty;
import org.fisco.bcos.sdk.crypto.CryptoSuite;
import org.fisco.bcos.sdk.crypto.keypair.CryptoKeyPair;
import org.fisco.bcos.sdk.model.CryptoType;
import org.fisco.bcos.sdk.model.TransactionReceipt;
import org.fisco.bcos.sdk.transaction.model.exception.ContractException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import com.alibaba.fastjson2.JSONWriter;
import com.ruoyi.system.contract.MedicalEvidenceV2;
import com.ruoyi.system.domain.MedicalRecord;
import com.ruoyi.system.domain.MedicalRecordEvidence;
import com.ruoyi.system.domain.MedicalRecordVersion;
import com.ruoyi.system.service.DoctorSignatureService;
import com.ruoyi.system.service.MedicalRecordCanonicalizer;
import com.ruoyi.system.service.MedicalRecordHasher;
import com.ruoyi.system.service.blockchain.EvidenceOnChainReceipt;
import com.ruoyi.system.service.blockchain.EvidenceReceiptProjection;
import com.ruoyi.system.service.blockchain.EvidenceStoreCommand;
import com.ruoyi.system.service.blockchain.HotAccountPem;
import com.ruoyi.system.service.blockchain.StrictEvidenceVerifier;
import com.ruoyi.system.service.blockchain.V2RegistryRegistrar;
import com.ruoyi.system.service.impl.FiscoBlockchainEvidenceGateway;

/**
 * #129 测试链演练（默认跳过，仅 -Dmeditrust.v2.chain.test=true 时在真实 FISCO 链上执行）：
 *
 * <ol>
 *   <li>owner 密钥仅存在于本演练内存（绝不写入应用配置/仓库），生成新的受口令保护热账户 PEM；</li>
 *   <li>owner 部署 MedicalEvidenceV2；V2GovernanceOps 幂等加入新热账户 submitters、登记医生公钥；
 *       旧泄露地址绝不出现在白名单；</li>
 *   <li>FiscoBlockchainEvidenceGateway 使用「加密 PEM + 口令」加载热账户（与生产同一路径），
 *       通过网关写 V2 成功，StrictEvidenceVerifier 严格验真 TRUSTED；</li>
 *   <li>owner 吊销该医生公钥：同一公钥的新存证被链上拒绝（回执失败 / revert signerPubKey not registered），
 *       但历史存证仍可严格验真 TRUSTED；</li>
 *   <li>重复执行治理不再发交易（幂等）；V2RegistryRegistrar 在 H2（MySQL 模式）上登记 PREPARING 且
 *       不改变 V1 ACTIVE_WRITE —— 完整结果写入系统属性指定的演练记录文件。</li>
 * </ol>
 */
@EnabledIfSystemProperty(named = "meditrust.v2.chain.test", matches = "true")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class Issue129V2GovernanceDrillTest {

    private static final String MASTER = "MediTrustDemoMasterKey_2026_32B!";
    private static final String HOT_PASSWORD = "Issue129_Drill_HotAccount#Pwd";
    private static final String V1_ADDRESS = "0xfd1dc8cc0ecc4cfc357ee8b2158272142813b006";

    private static BcosSDK sdk;
    private static Client client;
    private static int groupId;
    private static Path certPath;
    private static Path workDir;
    private static CryptoKeyPair ownerKey;
    private static CryptoKeyPair hotKey;
    private static Path hotPem;
    private static MedicalEvidenceV2 contract;
    private static String v2Address;
    private static DoctorSignatureService signatureService;
    private static DoctorSignatureService.KeyMaterial doctorA;
    private static DoctorSignatureService.KeyMaterial doctorB;
    private static MedicalRecord record;
    private static MedicalRecordVersion version;
    private static String contentHash;
    private static String doctorSignature;
    private static EvidenceOnChainReceipt receipt;
    private static FiscoBlockchainEvidenceGateway gateway;
    private static final List<FiscoBlockchainEvidenceGateway> extraGateways = new ArrayList<FiscoBlockchainEvidenceGateway>();
    private static StrictEvidenceVerifier verifier;
    private static MedicalRecordEvidence evidence;

    private static JSONObject drillLog = new JSONObject();

    private static Path findCertPath() {
        String prop = System.getProperty("fisco.test.certPath");
        if (prop != null && !prop.trim().isEmpty()) {
            return Paths.get(prop.trim());
        }
        Path dir = Paths.get("").toAbsolutePath();
        for (int i = 0; i < 6 && dir != null; i++) {
            Path[] candidates = new Path[] {
                    dir.resolve("secrets/fisco/conf"),
                    dir.resolve("HRIP_Backend_match/secrets/fisco/conf")
            };
            for (Path c : candidates) {
                if (Files.isRegularFile(c.resolve("ca.crt")) && Files.isRegularFile(c.resolve("sdk.crt"))
                        && Files.isRegularFile(c.resolve("sdk.key"))) {
                    return c;
                }
            }
            dir = dir.getParent();
        }
        throw new IllegalStateException("找不到测试链证书目录（可用 -Dfisco.test.certPath=... 指定）");
    }

    private static ConfigProperty configProperty(Path certDir, String peers) {
        ConfigProperty property = new ConfigProperty();
        Map<String, Object> cryptoMaterial = new HashMap<String, Object>();
        cryptoMaterial.put("certPath", certDir.toAbsolutePath().toString());
        property.setCryptoMaterial(cryptoMaterial);
        Map<String, Object> network = new HashMap<String, Object>();
        network.put("peers", Arrays.asList(peers.split(",")));
        property.setNetwork(network);
        return property;
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        Class<?> c = target.getClass();
        while (c != null) {
            try {
                Field f = c.getDeclaredField(name);
                f.setAccessible(true);
                f.set(target, value);
                return;
            } catch (NoSuchFieldException e) {
                c = c.getSuperclass();
            }
        }
        throw new NoSuchFieldException(name);
    }

    private static String runCli(Map<String, String> env, String... args) throws Exception {
        V2GovernanceCli.setEnvOverride(env);
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        V2GovernanceCli.setOutputSink(new PrintStream(buf, true, "UTF-8"));
        try {
            V2GovernanceCli.run(args);
        } finally {
            V2GovernanceCli.setEnvOverride(null);
            V2GovernanceCli.setOutputSink(null);
        }
        return new String(buf.toByteArray(), StandardCharsets.UTF_8).trim();
    }

    @BeforeAll
    static void deployAndGovern() throws Exception {
        String peers = System.getProperty("fisco.test.peers", "127.0.0.1:20200");
        groupId = Integer.parseInt(System.getProperty("fisco.test.groupId", "1"));
        certPath = findCertPath();
        workDir = Files.createTempDirectory("meditrust-issue129-drill-");
        drillLog.put("startedAt", java.time.OffsetDateTime.now().toString());
        drillLog.put("groupId", groupId);
        drillLog.put("certPath", certPath.toAbsolutePath().toString());

        ConfigProperty property = configProperty(certPath, peers);
        // 演练 SDK 本身不配置任何 account（不加载旧明文密钥）；owner 由内存中的测试密钥显式传入
        sdk = new BcosSDK(new ConfigOption(property));
        client = sdk.getClient(groupId);
        assertNotNull(client, "SDK 未返回 client");
        long blockNumber = client.getBlockNumber().getBlockNumber().longValue();
        drillLog.put("chainBlockNumberBefore", blockNumber);

        CryptoSuite suite = new CryptoSuite(CryptoType.ECDSA_TYPE);
        ownerKey = suite.createKeyPair();
        // owner 私钥仅存在于本次演练内存，不写盘、不打印
        drillLog.put("ownerAddress", V2GovernanceOps.normalizeAddress(ownerKey.getAddress()));
        assertFalse(HotAccountPem.isLeakedAddress(ownerKey.getAddress()));

        // 1) 生成新的受口令保护热账户 PEM（与生产同一工具）
        hotPem = workDir.resolve("hot-account.pem");
        Map<String, String> env = new HashMap<String, String>();
        env.put("FISCO_ACCOUNT_PASSWORD", HOT_PASSWORD);
        env.put("FISCO_OWNER_PRIVATE_KEY", ownerKey.getHexPrivateKey());
        JSONObject gen = JSON.parseObject(runCli(env, "generate-hot-account", "--out=" + hotPem));
        assertTrue(gen.getBooleanValue("created"));
        hotKey = HotAccountPem.loadKeyPair(hotPem, HOT_PASSWORD.toCharArray());
        String hotAddress = V2GovernanceOps.normalizeAddress(hotKey.getAddress());
        assertEquals(hotAddress, gen.getString("address"));
        assertFalse(HotAccountPem.isLeakedAddress(hotAddress));
        drillLog.put("hotAccountAddress", hotAddress);

        // 2) owner 部署 V2
        contract = MedicalEvidenceV2.deploy(client, ownerKey);
        TransactionReceipt deployReceipt = contract.getDeployReceipt();
        V2GovernanceOps.requireSuccess(deployReceipt, "MedicalEvidenceV2.deploy");
        v2Address = V2GovernanceOps.normalizeAddress(contract.getContractAddress());
        String runtimeCode = client.getCode(v2Address).getCode();
        assertTrue(runtimeCode.replace("0x", "").length() > 1000, "链上运行时字节码为空");
        drillLog.put("v2ContractAddress", v2Address);
        drillLog.put("deployTxHash", deployReceipt.getTransactionHash());
        drillLog.put("deployBlockNumber", deployReceipt.getBlockNumber());
        drillLog.put("runtimeCodeBytes", runtimeCode.replace("0x", "").length() / 2);
        drillLog.put("codeHash", V2GovernanceOps.runtimeCodeHash(runtimeCode));
        assertEquals(V2GovernanceOps.normalizeAddress(ownerKey.getAddress()),
                V2GovernanceOps.normalizeAddress(contract.owner()));

        // 3) 医生签名密钥（真实 secp256r1 EC + 真实签名）
        signatureService = new DoctorSignatureService();
        doctorA = signatureService.generateKeyMaterial(MASTER);
        doctorB = signatureService.generateKeyMaterial(MASTER);
        V2GovernanceOps.validateDoctorPubKey(doctorA.getPublicKeyBase64());
        V2GovernanceOps.validateDoctorPubKey(doctorB.getPublicKeyBase64());

        // 4) owner 治理：新热账户加入 submitters + 登记医生公钥；旧泄露地址绝不在白名单
        V2GovernanceOps.ApplyResult applied = V2GovernanceOps.applyGovernance(client, ownerKey, v2Address, hotAddress,
                Arrays.asList(doctorA.getPublicKeyBase64(), doctorB.getPublicKeyBase64()));
        assertTrue(Boolean.TRUE.equals(contract.submitters(hotAddress)));
        assertTrue(Boolean.TRUE.equals(contract.isDoctorKeyRegistered(doctorA.getPublicKeyBase64())));
        assertTrue(Boolean.TRUE.equals(contract.isDoctorKeyRegistered(doctorB.getPublicKeyBase64())));
        for (String leaked : HotAccountPem.LEGACY_LEAKED_ADDRESSES) {
            assertFalse(Boolean.TRUE.equals(contract.submitters(leaked)), "旧泄露地址出现在白名单: " + leaked);
        }
        drillLog.put("addSubmitterTxHash", applied.addSubmitterTxHash);
        drillLog.put("doctorKeysRegisteredNow", applied.doctorKeysRegisteredNow);
        drillLog.put("registerDoctorTxHashes", applied.registerDoctorTxHashes);

        // 5) 幂等：再次治理不应再发任何交易
        V2GovernanceOps.ApplyResult again = V2GovernanceOps.applyGovernance(client, ownerKey, v2Address, hotAddress,
                Arrays.asList(doctorA.getPublicKeyBase64(), doctorB.getPublicKeyBase64()));
        assertTrue(again.submitterAlreadyAllowed);
        assertEquals(null, again.addSubmitterTxHash);
        assertEquals(0, again.doctorKeysRegisteredNow);
        assertTrue(again.registerDoctorTxHashes.isEmpty());
        drillLog.put("governanceIdempotentSecondRun", true);

        // 6) 网关使用「加密 PEM + 环境口令」加载热账户（与生产完全同一路径）
        // 网关生命周期与演练 SDK 绑定：共享底层 Netty，绝不在其它 SDK/Client 仍使用时 destroy
        gateway = new FiscoBlockchainEvidenceGateway();
        ConfigProperty gatewayProperty = configProperty(certPath, peers);
        // 模拟 Spring 的 @Value 注入：证书目录、热账户路径与口令
        setField(gateway, "configProperty", gatewayProperty);
        setField(gateway, "hotAccountFilePath", hotPem.toAbsolutePath().toString());
        setField(gateway, "hotAccountPassword", HOT_PASSWORD);
        setField(gateway, "groupId", Integer.valueOf(groupId));
        // 网关默认写目标仍是 V1；本演练用显式地址方法把 V2 作为锚定合约（与 #130 路由解耦）
        setField(gateway, "evidenceContractAddress", V1_ADDRESS);
        Client gatewayClient = gateway.requireChainClient();
        assertEquals(hotAddress, V2GovernanceOps.normalizeAddress(
                gatewayClient.getCryptoSuite().getCryptoKeyPair().getAddress()),
                "网关必须实际使用新热账户，而非 SDK 随机密钥或旧账户");
        assertFalse(HotAccountPem.isLeakedAddress(gatewayClient.getCryptoSuite().getCryptoKeyPair().getAddress()));

        // 7) 构造真实规范化记录 + 医生真实签名
        record = new MedicalRecord();
        record.setId(129001L);
        record.setPatientSysUserId(3L);
        record.setDoctorSysUserId(7L);
        record.setVersionNo(1);
        record.setStatus(MedicalRecord.STATUS_EVIDENCED);
        record.setPatientName("张三");
        record.setDoctorName("王医生");
        record.setHospitalName("市医院");
        record.setDepartment("内科");
        record.setCurrentMedicalHistory("咳嗽三天");
        record.setPastMedicalHistory("无");
        record.setRegistrationInfo("门诊");
        String snapshot = MedicalRecordCanonicalizer.canonicalJson(
                MedicalRecordHasher.canonicalFieldsForVersion(record, MedicalRecordVersion.CANONICAL_V1));
        contentHash = MedicalRecordHasher.hashSnapshot(snapshot, MedicalRecordVersion.CANONICAL_V1);
        doctorSignature = signatureService.sign(contentHash, doctorA.getPrivateKeyCipher(), MASTER);
        record.setContentHash(contentHash);
        version = new MedicalRecordVersion();
        version.setRecordId(record.getId());
        version.setVersionNo(1);
        version.setCanonicalVersion(MedicalRecordVersion.CANONICAL_V1);
        version.setSnapshot(snapshot);
        version.setContentHash(contentHash);
        version.setDoctorSignature(doctorSignature);
        version.setSignerPubKey(doctorA.getPublicKeyBase64());

        EvidenceStoreCommand cmd = new EvidenceStoreCommand();
        cmd.setRecordId(record.getId());
        cmd.setVersionNo(1);
        cmd.setContentHash(contentHash);
        cmd.setDoctorSignature(doctorSignature);
        cmd.setSignerPubKey(doctorA.getPublicKeyBase64());
        cmd.setOperatorId(7L);

        // 8) 新热账户通过网关写 V2 成功
        receipt = gateway.storeEvidenceAt(Integer.valueOf(groupId), v2Address, cmd);
        assertNotNull(receipt);
        assertEquals(MedicalRecordEvidence.STATUS_EVIDENCED, receipt.getStatus());
        assertNotNull(receipt.getTxHash());
        assertTrue(receipt.getTxHash().matches("^0x[0-9a-fA-F]{64}$"));
        drillLog.put("storeEvidenceTxHash", receipt.getTxHash());
        drillLog.put("storeEvidenceBlockNumber", receipt.getBlockNumber());
        drillLog.put("storeEvidenceContract", receipt.getContractAddress());

        evidence = new MedicalRecordEvidence();
        evidence.setRecordId(record.getId());
        evidence.setVersionNo(1);
        evidence.setContentHash(contentHash);
        evidence.setDoctorSignature(doctorSignature);
        evidence.setSignerPubKey(doctorA.getPublicKeyBase64());
        evidence.setTxHash(receipt.getTxHash());
        evidence.setBlockNumber(receipt.getBlockNumber());
        evidence.setAnchorContractAddress(v2Address);
        evidence.setGroupId(groupId);
        evidence.setStatus(MedicalRecordEvidence.STATUS_EVIDENCED);
        evidence.setEvidenceTime(receipt.getEvidenceTime());

        verifier = new StrictEvidenceVerifier(gateway, signatureService,
                new EvidenceReceiptProjection(), Integer.valueOf(groupId));
        JSONObject verified = verifier.verify(record, version, evidence, MedicalRecordVersion.CANONICAL_V1);
        assertEquals("TRUSTED", verified.getString("verificationStatus"), verified.toJSONString());
        assertTrue(verified.getBooleanValue("trusted"), verified.toJSONString());
        assertTrue(verified.getBooleanValue("hashMatch"));
        assertTrue(verified.getBooleanValue("signatureValid"));
        assertTrue(verified.getBooleanValue("chainReceipt"));
        assertTrue(verified.getBooleanValue("pubKeyChainMatch"));
        assertTrue(verified.getBooleanValue("txReceiptVerified"));
        assertTrue(verified.getJSONArray("reasonCodes").isEmpty(), verified.toJSONString());
        drillLog.put("strictVerifyBeforeRevoke", verified);
    }

    @Test
    @Order(1)
    @DisplayName("演练 1：新热账户写 V2 成功且严格验真 TRUSTED；重复写同版本同哈希幂等")
    void newHotAccountWritesV2AndStrictVerifyTrusted() throws Exception {
        assertNotNull(receipt);
        assertEquals("TRUSTED", drillLog.getJSONObject("strictVerifyBeforeRevoke").getString("verificationStatus"));
        // 同一 (recordId, versionNo) 同哈希同签名重复存证：合约幂等返回成功，链上内容不变
        MedicalEvidenceV2 hotContract = MedicalEvidenceV2.load(v2Address, gateway.requireChainClient(), hotKey);
        TransactionReceipt replay = hotContract.storeEvidence(BigInteger.valueOf(record.getId()), BigInteger.ONE,
                contentHash, doctorSignature, doctorA.getPublicKeyBase64());
        V2GovernanceOps.requireSuccess(replay, "storeEvidence(replay)");
        // 链上主哈希仍为该版本；getRecordVersionCount 不因重复写而增加
        assertEquals(BigInteger.ONE, hotContract.getRecordVersionCount(BigInteger.valueOf(record.getId())));
        drillLog.put("storeEvidenceReplayTxHash", replay.getTransactionHash());
    }

    @Test
    @Order(2)
    @DisplayName("演练 2：owner 吊销医生公钥后，同一公钥新存证被链上拒绝，历史存证仍严格验真 TRUSTED")
    void revokedDoctorKeyRejectsNewEvidenceButHistoryStaysTrusted() throws Exception {
        // 使用同一个存活网关的 Client（账户为热账户）读链上状态；base client/contract 仍在同一 JVM 内复用
        Client liveClient = gateway.requireChainClient();
        MedicalEvidenceV2 viewer = MedicalEvidenceV2.load(v2Address, liveClient, hotKey);
        assertTrue(Boolean.TRUE.equals(viewer.isDoctorKeyRegistered(doctorA.getPublicKeyBase64())));
        // owner 吊销 doctorA（真实 owner 私钥，仅内存）
        TransactionReceipt revokeReceipt = contract.revokeDoctorKey(doctorA.getPublicKeyBase64());
        V2GovernanceOps.requireSuccess(revokeReceipt, "revokeDoctorKey");
        assertFalse(Boolean.TRUE.equals(viewer.isDoctorKeyRegistered(doctorA.getPublicKeyBase64())));
        assertTrue(Boolean.TRUE.equals(viewer.isDoctorKeyRegistered(doctorB.getPublicKeyBase64())));
        drillLog.put("revokeDoctorTxHash", revokeReceipt.getTransactionHash());
        drillLog.put("revokeDoctorBlockNumber", revokeReceipt.getBlockNumber());

        // 新存证：同医生公钥、新版本号，链上必须拒绝
        String newHash = "b2".repeat(32);
        String newSig = signatureService.sign(newHash, doctorA.getPrivateKeyCipher(), MASTER);
        MedicalEvidenceV2 hotContract = MedicalEvidenceV2.load(v2Address, liveClient, hotKey);
        TransactionReceipt rejected = hotContract.storeEvidence(BigInteger.valueOf(record.getId()), BigInteger.valueOf(2),
                newHash, newSig, doctorA.getPublicKeyBase64());
        assertFalse(V2GovernanceOps.isSuccessful(rejected), "吊销后同公钥新存证不应成功: " + rejected.getStatus());
        String rejectReason = null;
        try {
            V2GovernanceOps.requireSuccess(rejected, "storeEvidence(after revoke)");
        } catch (IllegalStateException e) {
            rejectReason = e.getMessage();
        }
        assertNotNull(rejectReason);
        assertTrue(rejectReason.contains("signerPubKey not registered"), rejectReason);
        assertFalse(Boolean.TRUE.equals(hotContract.hasEvidence(BigInteger.valueOf(record.getId()), BigInteger.valueOf(2), newHash)));
        drillLog.put("revokedDoctorNewEvidenceTxHash", rejected.getTransactionHash());
        drillLog.put("revokedDoctorNewEvidenceStatus", rejected.getStatus());
        drillLog.put("revokedDoctorNewEvidenceRejected", true);
        drillLog.put("revokedDoctorNewEvidenceRejectMessage", rejectReason);

        // 历史存证（版本 1）仍在链上且严格验真 TRUSTED（使用新的只读网关实例复验，不销毁）
        FiscoBlockchainEvidenceGateway readGateway = new FiscoBlockchainEvidenceGateway();
        extraGateways.add(readGateway);
        setField(readGateway, "configProperty", configProperty(certPath, System.getProperty("fisco.test.peers", "127.0.0.1:20200")));
        setField(readGateway, "hotAccountFilePath", hotPem.toAbsolutePath().toString());
        setField(readGateway, "hotAccountPassword", HOT_PASSWORD);
        setField(readGateway, "groupId", Integer.valueOf(groupId));
        setField(readGateway, "evidenceContractAddress", V1_ADDRESS);
        // 注意：FISCO SDK 2.9.1 的 Netty 生命周期在同一 JVM 内相互影响，所有 SDK/网关统一在 @AfterAll 收尾
        StrictEvidenceVerifier readVerifier = new StrictEvidenceVerifier(readGateway, signatureService,
                new EvidenceReceiptProjection(), Integer.valueOf(groupId));
        JSONObject afterRevoke = readVerifier.verify(record, version, evidence, MedicalRecordVersion.CANONICAL_V1);
        assertEquals("TRUSTED", afterRevoke.getString("verificationStatus"), afterRevoke.toJSONString());
        assertTrue(afterRevoke.getBooleanValue("trusted"), afterRevoke.toJSONString());
        assertTrue(afterRevoke.getJSONArray("reasonCodes").isEmpty(), afterRevoke.toJSONString());
        drillLog.put("strictVerifyAfterRevoke", afterRevoke);
        drillLog.put("historyStillTrustedAfterRevoke", true);
        drillLog.put("strictVerifyAfterRevokeViaFreshGateway", true);

        // 读回确认：吊销只影响未来 storeEvidence，历史查询不受影响
        assertTrue(Boolean.TRUE.equals(contract.hasEvidence(BigInteger.valueOf(record.getId()), BigInteger.ONE, contentHash)));
        // 重复吊销幂等（不发失败交易：已为 false 时 CLI/Ops 直接返回）
        String already = V2GovernanceOps.revokeDoctorKey(liveClient, ownerKey, v2Address, doctorA.getPublicKeyBase64());
        assertEquals(null, already);
        drillLog.put("revokeIdempotent", true);
    }

    @Test
    @Order(3)
    @DisplayName("演练 3：V2RegistryRegistrar 登记 PREPARING 且不改变 V1 ACTIVE_WRITE（MySQL 模式 H2）")
    void registryPreparingKeepsV1ActiveWrite() throws Exception {
        String url = "jdbc:h2:mem:issue129_registry_" + UUID.randomUUID().toString().replace("-", "")
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        try (Connection conn = DriverManager.getConnection(url, "sa", "")) {
            try (Statement st = conn.createStatement()) {
                // H2(MySQL 模式) 不支持在生成列上建 UNIQUE KEY；生产 MySQL 的唯一约束见 sql/upgrade_t13_contract_registry.sql
                st.execute("CREATE TABLE medical_contract_registry ("
                        + "id BIGINT AUTO_INCREMENT PRIMARY KEY,"
                        + "contract_name VARCHAR(128) NOT NULL DEFAULT 'MedicalEvidence',"
                        + "contract_version VARCHAR(32) NOT NULL DEFAULT 'V1',"
                        + "contract_address VARCHAR(128),"
                        + "group_id INT NOT NULL DEFAULT 1,"
                        + "code_hash VARCHAR(128),"
                        + "deploy_tx_hash VARCHAR(128),"
                        + "role VARCHAR(32) NOT NULL DEFAULT 'READ_ONLY',"
                        + "remark VARCHAR(500),"
                        + "created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,"
                        + "updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,"
                        + "CONSTRAINT uk_contract_group_version_addr UNIQUE (group_id, contract_version, contract_address))");
                st.execute("INSERT INTO medical_contract_registry (contract_name, contract_version, contract_address, group_id, role) VALUES "
                        + "('MedicalEvidence','V1','" + V1_ADDRESS + "'," + groupId + ",'ACTIVE_WRITE')");
            }
            JSONObject first = V2RegistryRegistrar.ensureV2Preparing(conn, groupId, v2Address,
                    drillLog.getString("codeHash"), drillLog.getString("deployTxHash"), "issue129 drill");
            assertEquals("INSERTED", first.getString("action"));
            assertEquals("PREPARING", first.getString("role"));
            assertEquals(V1_ADDRESS, V2GovernanceOps.normalizeAddress(first.getString("activeWriteAfter")));
            assertEquals(V1_ADDRESS, V2GovernanceOps.normalizeAddress(first.getString("activeWriteBefore")));

            JSONObject second = V2RegistryRegistrar.ensureV2Preparing(conn, groupId, v2Address,
                    drillLog.getString("codeHash"), drillLog.getString("deployTxHash"), "issue129 drill rerun");
            assertEquals("UPDATED", second.getString("action"));
            assertEquals("PREPARING", second.getString("role"));
            assertEquals(first.getLong("id"), second.getLong("id"));
            assertEquals(V1_ADDRESS, V2GovernanceOps.normalizeAddress(second.getString("activeWriteAfter")));

            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT contract_version, contract_address, role, code_hash, deploy_tx_hash FROM medical_contract_registry ORDER BY id")) {
                try (ResultSet rs = ps.executeQuery()) {
                    List<String> rows = new ArrayList<String>();
                    while (rs.next()) {
                        rows.add(rs.getString(1) + "|" + rs.getString(2) + "|" + rs.getString(3) + "|"
                                + rs.getString(4) + "|" + rs.getString(5));
                    }
                    assertEquals(2, rows.size(), rows.toString());
                    assertTrue(rows.get(0).startsWith("V1|" + V1_ADDRESS + "|ACTIVE_WRITE|"), rows.toString());
                    assertTrue(rows.get(1).startsWith("V2|" + v2Address + "|PREPARING|" + drillLog.getString("codeHash")),
                            rows.toString());
                }
            }
            JSONObject rollback = V2RegistryRegistrar.rollbackToV1(conn, groupId, V1_ADDRESS);
            assertEquals(V1_ADDRESS, V2GovernanceOps.normalizeAddress(rollback.getString("activeWrite")));
            try (Statement st = conn.createStatement();
                    ResultSet rs = st.executeQuery("SELECT role FROM medical_contract_registry WHERE contract_version='V2'")) {
                assertTrue(rs.next());
                assertEquals("READ_ONLY", rs.getString(1));
            }
            drillLog.put("registryPreparingInsert", first);
            drillLog.put("registryPreparingRerun", second);
            drillLog.put("registryRollback", rollback);
        }
    }

    @AfterAll
    static void writeDrillRecord() throws Exception {
        try {
            if (drillLog == null) {
                return;
            }
            drillLog.put("finishedAt", java.time.OffsetDateTime.now().toString());
            String out = System.getProperty("meditrust.v2.chain.drill.record");
            if (out == null || out.trim().isEmpty()) {
                out = "target/issue129-v2-governance-drill-record.json";
            }
            Path target = Paths.get(out).toAbsolutePath();
            if (target.getParent() != null) {
                Files.createDirectories(target.getParent());
            }
            Files.write(target, JSON.toJSONString(drillLog, JSONWriter.Feature.PrettyFormat, JSONWriter.Feature.WriteMapNullValue)
                    .getBytes(StandardCharsets.UTF_8));
            System.out.println("[issue129-drill] 演练记录已写入: " + target);
        } finally {
            for (FiscoBlockchainEvidenceGateway extra : extraGateways) {
                try {
                    extra.destroy();
                } catch (RuntimeException ignored) {
                    // 收尾失败不掩盖演练结果
                }
            }
            if (gateway != null) {
                try {
                    gateway.destroy();
                } catch (RuntimeException ignored) {
                    // 收尾失败不掩盖演练结果
                }
            }
            if (sdk != null) {
                try {
                    sdk.stopAll();
                } catch (RuntimeException ignored) {
                    // 收尾失败不掩盖演练结果
                }
            }
            V2GovernanceCli.setEnvOverride(null);
            V2GovernanceCli.setOutputSink(null);
        }
    }
}
