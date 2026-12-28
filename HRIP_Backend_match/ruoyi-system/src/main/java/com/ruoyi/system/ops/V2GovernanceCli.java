package com.ruoyi.system.ops;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.fisco.bcos.sdk.BcosSDK;
import org.fisco.bcos.sdk.client.Client;
import org.fisco.bcos.sdk.config.ConfigOption;
import org.fisco.bcos.sdk.config.model.ConfigProperty;
import org.fisco.bcos.sdk.crypto.CryptoSuite;
import org.fisco.bcos.sdk.crypto.keypair.CryptoKeyPair;
import org.fisco.bcos.sdk.model.CryptoType;
import org.fisco.bcos.sdk.model.TransactionReceipt;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import com.ruoyi.system.contract.MedicalEvidenceV2;
import com.ruoyi.system.service.blockchain.HotAccountPem;
import com.ruoyi.system.service.blockchain.V2RegistryRegistrar;

/**
 * #129：V2 部署与治理运维 CLI（纯 Java，无 Spring 容器依赖）。
 *
 * <p>子命令：
 * <pre>
 *   generate-hot-account --out=path            用 FISCO_ACCOUNT_PASSWORD 生成受口令保护的新热账户 PEM（不覆盖已有文件）
 *   hot-address --pem=path                     从加密 PEM 派生并打印热账户地址（需要 FISCO_ACCOUNT_PASSWORD）
 *   deploy --state=path                        用 FISCO_OWNER_PRIVATE_KEY 离线部署 V2，写状态文件（含地址/部署交易/运行时字节码哈希）
 *   govern --state=path [--doctors-file=path]  用 owner 幂等执行：加新热账户进 submitters、登记医生公钥
 *   register --state=path                      幂等把 V2 登记为 PREPARING（不 demote 现有 ACTIVE_WRITE）
 *   revoke-doctor --state=path --pubkey-file=p owner 幂等吊销某医生公钥
 *   rollback --jdbc-url=... --v1-address=0x..  回滚：V2 -> READ_ONLY，V1 -> ACTIVE_WRITE（不删记录）
 *   status --state=path                        打印状态文件摘要（不含任何密钥）
 * </pre>
 *
 * <p>所有密钥都只从环境变量读取：FISCO_OWNER_PRIVATE_KEY（仅离线运维机）、FISCO_ACCOUNT_PASSWORD（热账户 PEM 口令）。
 * 参数中永远不接受私钥或口令，输出中永不打印它们。
 */
public final class V2GovernanceCli {

    private V2GovernanceCli() {
    }

    public static void main(String[] args) {
        try {
            run(args);
        } catch (Throwable t) {
            // 统一走 stderr，退出码 1；消息里不含密钥（调用方已保证）
            System.err.println("[v2-ops] ERROR: " + t.getClass().getSimpleName() + ": " + t.getMessage());
            System.exit(1);
        }
    }

    static void run(String[] args) throws Exception {
        if (args.length == 0) {
            throw new IllegalArgumentException("缺少子命令；可用: generate-hot-account | hot-address | deploy | govern | register | revoke-doctor | rollback | status");
        }
        String command = args[0].trim().toLowerCase(Locale.ROOT);
        Map<String, String> opts = parseOptions(args, 1);
        switch (command) {
            case "generate-hot-account":
                generateHotAccount(opts);
                break;
            case "hot-address":
                hotAddress(opts);
                break;
            case "deploy":
                deploy(opts);
                break;
            case "govern":
                govern(opts);
                break;
            case "register":
                register(opts);
                break;
            case "revoke-doctor":
                revokeDoctor(opts);
                break;
            case "rollback":
                rollback(opts);
                break;
            case "status":
                status(opts);
                break;
            default:
                throw new IllegalArgumentException("未知子命令: " + command);
        }
    }

    private static Map<String, String> parseOptions(String[] args, int from) {
        Map<String, String> opts = new HashMap<String, String>();
        for (int i = from; i < args.length; i++) {
            String a = args[i];
            if (!a.startsWith("--")) {
                throw new IllegalArgumentException("无法识别的参数（选项需 --name=value）: " + a);
            }
            String body = a.substring(2);
            int eq = body.indexOf('=');
            if (eq < 0) {
                if (i + 1 >= args.length) {
                    throw new IllegalArgumentException("选项缺少值: " + a);
                }
                opts.put(body, args[++i]);
            } else {
                opts.put(body.substring(0, eq), body.substring(eq + 1));
            }
        }
        return opts;
    }

    private static String opt(Map<String, String> opts, String name, String defaultVal) {
        String v = opts.get(name);
        return v == null ? defaultVal : v;
    }

    private static String requireOpt(Map<String, String> opts, String name) {
        String v = opts.get(name);
        if (v == null || v.trim().isEmpty()) {
            throw new IllegalArgumentException("缺少必需参数 --" + name + "=");
        }
        return v.trim();
    }

    /** 仅测试用：注入环境变量替身（生产路径始终读 System.getenv）。 */
    private static volatile Map<String, String> envOverride;

    static void setEnvOverride(Map<String, String> override) {
        envOverride = override;
    }

    private static String env(String name) {
        Map<String, String> o = envOverride;
        String v = o != null ? o.get(name) : System.getenv(name);
        return v == null ? null : v.trim();
    }

    private static String envOrOpt(Map<String, String> opts, String optName, String envName) {
        String v = opt(opts, optName, null);
        if (v == null || v.trim().isEmpty()) {
            v = env(envName);
        }
        return v == null ? null : v.trim();
    }

    // ------------------------------------------------------------------ hot account

    private static void generateHotAccount(Map<String, String> opts) throws Exception {
        String out = requireOpt(opts, "out");
        Path outPath = Paths.get(out);
        String password = env("FISCO_ACCOUNT_PASSWORD");
        if (password == null || password.isEmpty()) {
            throw new IllegalStateException("请通过环境变量 FISCO_ACCOUNT_PASSWORD 提供热账户 PEM 口令（不得通过命令行参数传入）");
        }
        JSONObject result = new JSONObject();
        result.put("path", outPath.toAbsolutePath().toString());
        if (Files.exists(outPath)) {
            // 幂等：已存在则只验证「现有文件能否用当前口令解开」，绝不覆盖、绝不重新生成
            CryptoKeyPair existing = HotAccountPem.loadKeyPair(outPath, password.toCharArray());
            result.put("created", false);
            result.put("address", V2GovernanceOps.normalizeAddress(existing.getAddress()));
            result.put("message", "热账户 PEM 已存在且口令可解密，保持不变（绝不覆盖）");
            print(result);
            return;
        }
        CryptoKeyPair created = HotAccountPem.generateNew(outPath, password.toCharArray());
        result.put("created", true);
        result.put("address", V2GovernanceOps.normalizeAddress(created.getAddress()));
        result.put("message", "已生成新的受口令保护热账户 PEM（请把地址交给 owner 加入 V2 submitters 白名单）");
        print(result);
    }

    private static void hotAddress(Map<String, String> opts) throws Exception {
        String pem = requireOpt(opts, "pem");
        String password = env("FISCO_ACCOUNT_PASSWORD");
        if (password == null || password.isEmpty()) {
            throw new IllegalStateException("请通过环境变量 FISCO_ACCOUNT_PASSWORD 提供热账户 PEM 口令");
        }
        CryptoKeyPair kp = HotAccountPem.loadKeyPair(Paths.get(pem), password.toCharArray());
        JSONObject out = new JSONObject();
        out.put("address", V2GovernanceOps.normalizeAddress(kp.getAddress()));
        out.put("path", Paths.get(pem).toAbsolutePath().toString());
        print(out);
    }

    // ------------------------------------------------------------------ state file

    private static JSONObject readState(String path) throws IOException {
        Path p = Paths.get(path);
        if (!Files.isRegularFile(p)) {
            throw new IllegalStateException("状态文件不存在: " + p.toAbsolutePath() + "（先执行 deploy）");
        }
        String text = new String(Files.readAllBytes(p), StandardCharsets.UTF_8);
        JSONObject obj = JSON.parseObject(text);
        if (obj == null || obj.getString("contractAddress") == null) {
            throw new IllegalStateException("状态文件缺少 contractAddress: " + p.toAbsolutePath());
        }
        return obj;
    }

    private static void writeState(String path, JSONObject state) throws IOException {
        Path target = Paths.get(path).toAbsolutePath();
        if (target.getParent() != null) {
            Files.createDirectories(target.getParent());
        }
        Path tmp = target.resolveSibling(target.getFileName().toString() + ".tmp-" + System.nanoTime());
        Files.write(tmp, state.toJSONString(true).getBytes(StandardCharsets.UTF_8));
        try {
            Files.setPosixFilePermissions(tmp, PosixFilePermissions.fromString("rw-r-----"));
        } catch (UnsupportedOperationException ignored) {
            // Windows：由目录 ACL 控制
        }
        Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    private static void status(Map<String, String> opts) throws Exception {
        JSONObject state = readState(requireOpt(opts, "state"));
        JSONObject out = new JSONObject();
        out.put("contractAddress", state.getString("contractAddress"));
        out.put("contractVersion", "V2");
        out.put("codeHash", state.getString("codeHash"));
        out.put("deployTxHash", state.getString("deployTxHash"));
        out.put("groupId", state.getIntValue("groupId"));
        out.put("ownerAddress", state.getString("ownerAddress"));
        out.put("hotAccountAddress", state.getString("hotAccountAddress"));
        out.put("doctorKeysTotal", state.getIntValue("doctorKeysTotal"));
        out.put("registryRole", state.getString("registryRole"));
        out.put("revokedPubKeySha256", state.getString("revokedPubKeySha256"));
        print(out);
    }

    // ------------------------------------------------------------------ deploy

    private static BcosSDK openSdk(Map<String, String> opts) throws Exception {
        String peers = opt(opts, "peers", envOrOpt(opts, "peers", "FISCO_NODES"));
        if (peers == null || peers.isEmpty()) {
            peers = "127.0.0.1:20200";
        }
        String certPath = opt(opts, "cert-path", envOrOpt(opts, "cert-path", "FISCO_CERT_PATH"));
        if (certPath == null || certPath.isEmpty()) {
            throw new IllegalStateException("缺少证书目录：请设置 FISCO_CERT_PATH 或 --cert-path（外部目录，绝不进 jar）");
        }
        ConfigProperty property = new ConfigProperty();
        Map<String, Object> cryptoMaterial = new HashMap<String, Object>();
        cryptoMaterial.put("certPath", certPath);
        property.setCryptoMaterial(cryptoMaterial);
        Map<String, Object> network = new HashMap<String, Object>();
        network.put("peers", Arrays.asList(peers.split(",")));
        property.setNetwork(network);
        // 注意：故意不设置 account —— SDK 不加载任何私钥；owner / 热账户由调用方显式传入。
        return new BcosSDK(new ConfigOption(property));
    }

    private static void deploy(Map<String, String> opts) throws Exception {
        String statePath = requireOpt(opts, "state");
        Path stateFile = Paths.get(statePath);
        if (Files.exists(stateFile)) {
            JSONObject existing = readState(statePath);
            JSONObject out = new JSONObject();
            out.put("deployed", false);
            out.put("message", "状态文件已存在，跳过部署（幂等）；如要重新部署请使用新的 --state 路径");
            out.put("contractAddress", existing.getString("contractAddress"));
            out.put("deployTxHash", existing.getString("deployTxHash"));
            print(out);
            return;
        }
        String ownerHex = env("FISCO_OWNER_PRIVATE_KEY");
        if (ownerHex == null || ownerHex.trim().isEmpty()) {
            throw new IllegalStateException("请通过环境变量 FISCO_OWNER_PRIVATE_KEY 提供 owner 私钥（仅离线运维机使用，绝不写入应用配置/仓库）");
        }
        int groupId = Integer.parseInt(opt(opts, "group", envOrOpt(opts, "group", "FISCO_GROUP_ID") == null ? "1" : envOrOpt(opts, "group", "FISCO_GROUP_ID")));
        BcosSDK sdk = null;
        try {
            sdk = openSdk(opts);
            Client client = sdk.getClient(groupId);
            if (client == null) {
                throw new IllegalStateException("FISCO SDK 未返回群组 " + groupId + " 的 Client");
            }
            CryptoSuite suite = new CryptoSuite(CryptoType.ECDSA_TYPE);
            CryptoKeyPair ownerKey = V2GovernanceOps.ownerKeyPairFromHex(ownerHex, suite);
            String ownerAddress = V2GovernanceOps.normalizeAddress(ownerKey.getAddress());
            HotAccountPem.requireNotLeakedAddress(ownerAddress, "V2 owner");

            MedicalEvidenceV2 contract = MedicalEvidenceV2.deploy(client, ownerKey);
            TransactionReceipt receipt = contract.getDeployReceipt();
            V2GovernanceOps.requireSuccess(receipt, "MedicalEvidenceV2.deploy");
            String address = V2GovernanceOps.normalizeAddress(contract.getContractAddress());
            String code = client.getCode(address).getCode();
            if (code == null || code.replace("0x", "").length() < 1000) {
                throw new IllegalStateException("部署后链上字节码为空: " + address);
            }
            String codeHash = V2GovernanceOps.runtimeCodeHash(code);
            String onChainOwner = V2GovernanceOps.normalizeAddress(contract.owner());
            if (!ownerAddress.equals(onChainOwner)) {
                throw new IllegalStateException("部署后 owner() 与部署密钥不一致: " + onChainOwner + " vs " + ownerAddress);
            }
            JSONObject state = new JSONObject();
            state.put("contractAddress", address);
            state.put("contractVersion", "V2");
            state.put("groupId", groupId);
            state.put("ownerAddress", ownerAddress);
            state.put("deployTxHash", receipt.getTransactionHash());
            state.put("deployBlockNumber", receipt.getBlockNumber());
            state.put("codeHash", codeHash);
            state.put("runtimeCodeBytes", code.replace("0x", "").length() / 2);
            state.put("deployedAt", java.time.OffsetDateTime.now().toString());
            writeState(statePath, state);
            JSONObject out = new JSONObject();
            out.put("deployed", true);
            out.put("contractAddress", address);
            out.put("deployTxHash", receipt.getTransactionHash());
            out.put("blockNumber", receipt.getBlockNumber());
            out.put("codeHash", codeHash);
            out.put("ownerAddress", ownerAddress);
            out.put("groupId", groupId);
            out.put("stateFile", stateFile.toAbsolutePath().toString());
            print(out);
        } finally {
            if (sdk != null) {
                sdk.stopAll();
            }
        }
    }

    // ------------------------------------------------------------------ govern

    private static void govern(Map<String, String> opts) throws Exception {
        String statePath = requireOpt(opts, "state");
        JSONObject state = readState(statePath);
        String ownerHex = env("FISCO_OWNER_PRIVATE_KEY");
        if (ownerHex == null || ownerHex.trim().isEmpty()) {
            throw new IllegalStateException("请通过环境变量 FISCO_OWNER_PRIVATE_KEY 提供 owner 私钥");
        }
        String pemPath = opt(opts, "hot-pem", envOrOpt(opts, "hot-pem", "FISCO_ACCOUNT_FILE_PATH"));
        if (pemPath == null || pemPath.isEmpty()) {
            throw new IllegalStateException("缺少热账户 PEM：请设置 FISCO_ACCOUNT_FILE_PATH 或 --hot-pem");
        }
        String password = env("FISCO_ACCOUNT_PASSWORD");
        if (password == null || password.isEmpty()) {
            throw new IllegalStateException("请通过环境变量 FISCO_ACCOUNT_PASSWORD 提供热账户 PEM 口令");
        }
        CryptoKeyPair hotKey = HotAccountPem.loadKeyPair(Paths.get(pemPath), password.toCharArray());
        String hotAddress = V2GovernanceOps.normalizeAddress(hotKey.getAddress());
        String stateHot = V2GovernanceOps.normalizeAddress(state.getString("hotAccountAddress"));
        if (stateHot != null && !stateHot.equals(hotAddress)) {
            throw new IllegalStateException("热账户 PEM 地址 " + hotAddress + " 与状态文件记录的 " + stateHot + " 不一致；拒绝治理（避免登记错误地址）");
        }

        List<String> doctorKeys = new ArrayList<String>();
        String doctorsFile = opt(opts, "doctors-file", null);
        if (doctorsFile != null && !doctorsFile.isEmpty()) {
            Path p = Paths.get(doctorsFile);
            if (!Files.isRegularFile(p)) {
                throw new IllegalStateException("医生公钥清单文件不存在: " + p.toAbsolutePath());
            }
            doctorKeys = V2GovernanceOps.parseDoctorKeyLines(Files.readAllLines(p, StandardCharsets.UTF_8));
        }
        int groupId = state.getIntValue("groupId") > 0 ? state.getIntValue("groupId") : 1;
        String address = state.getString("contractAddress");
        BcosSDK sdk = null;
        try {
            sdk = openSdk(opts);
            Client client = sdk.getClient(groupId);
            CryptoKeyPair ownerKey = V2GovernanceOps.ownerKeyPairFromHex(ownerHex, new CryptoSuite(CryptoType.ECDSA_TYPE));
            V2GovernanceOps.ApplyResult result = V2GovernanceOps.applyGovernance(client, ownerKey, address, hotAddress, doctorKeys);
            // 读回链上状态作为最终证据
            MedicalEvidenceV2 v2 = MedicalEvidenceV2.load(address, client, ownerKey);
            if (!Boolean.TRUE.equals(v2.submitters(hotAddress))) {
                throw new IllegalStateException("治理后 submitters(热账户) 仍非 true");
            }
            for (String k : doctorKeys) {
                if (!Boolean.TRUE.equals(v2.isDoctorKeyRegistered(k))) {
                    throw new IllegalStateException("治理后医生公钥仍未登记（sha256 前 12 位）: " + shortSha(k));
                }
            }
            for (String leaked : HotAccountPem.LEGACY_LEAKED_ADDRESSES) {
                if (Boolean.TRUE.equals(v2.submitters(leaked))) {
                    throw new IllegalStateException("旧泄露地址出现在 submitters 白名单: " + leaked);
                }
            }
            state.put("hotAccountAddress", hotAddress);
            state.put("submitterAlreadyAllowed", result.submitterAlreadyAllowed);
            if (result.addSubmitterTxHash != null) {
                state.put("addSubmitterTxHash", result.addSubmitterTxHash);
            }
            state.put("doctorKeysTotal", result.doctorKeysTotal);
            state.put("doctorKeysAlreadyRegistered", result.doctorKeysAlreadyRegistered);
            state.put("doctorKeysRegisteredNow", result.doctorKeysRegisteredNow);
            state.put("governanceAt", java.time.OffsetDateTime.now().toString());
            writeState(statePath, state);

            JSONObject out = new JSONObject();
            out.put("contractAddress", address);
            out.put("hotAccountAddress", hotAddress);
            out.put("submitterAlreadyAllowed", result.submitterAlreadyAllowed);
            out.put("addSubmitterTxHash", result.addSubmitterTxHash);
            out.put("doctorKeysTotal", result.doctorKeysTotal);
            out.put("doctorKeysAlreadyRegistered", result.doctorKeysAlreadyRegistered);
            out.put("doctorKeysRegisteredNow", result.doctorKeysRegisteredNow);
            out.put("registerDoctorTxHashes", result.registerDoctorTxHashes);
            out.put("message", "治理完成并已读回链上状态确认；重复执行不会再发交易");
            print(out);
        } finally {
            if (sdk != null) {
                sdk.stopAll();
            }
        }
    }

    private static String shortSha(String text) throws Exception {
        byte[] d = java.security.MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 6; i++) {
            sb.append(String.format("%02x", d[i]));
        }
        return sb.toString();
    }

    // ------------------------------------------------------------------ registry

    private static Connection openDb(Map<String, String> opts) throws Exception {
        String url = envOrOpt(opts, "jdbc-url", "DB_URL");
        if (url == null || url.isEmpty()) {
            throw new IllegalStateException("缺少 JDBC URL：请设置 DB_URL 或 --jdbc-url（例如 jdbc:mysql://127.0.0.1:3306/meditrust?...）");
        }
        String user = envOrOpt(opts, "db-user", "DB_USERNAME");
        if (user == null || user.isEmpty()) {
            user = "root";
        }
        String password = envOrOpt(opts, "db-password", "DB_PASSWORD");
        if (password == null) {
            password = "";
        }
        Class.forName("com.mysql.cj.jdbc.Driver");
        return DriverManager.getConnection(url, user, password);
    }

    private static void register(Map<String, String> opts) throws Exception {
        String statePath = requireOpt(opts, "state");
        JSONObject state = readState(statePath);
        int groupId = state.getIntValue("groupId") > 0 ? state.getIntValue("groupId") : 1;
        String address = V2GovernanceOps.normalizeAddress(state.getString("contractAddress"));
        String codeHash = state.getString("codeHash");
        String deployTxHash = state.getString("deployTxHash");
        String remark = "V2 deployed+governed; PREPARING by v2-ops (#129); owner=" + state.getString("ownerAddress")
                + "; hot=" + state.getString("hotAccountAddress");
        if (remark.length() > 500) {
            remark = remark.substring(0, 500);
        }
        try (Connection conn = openDb(opts)) {
            JSONObject out = V2RegistryRegistrar.ensureV2Preparing(conn, groupId, address, codeHash, deployTxHash, remark);
            out.put("contractAddress", address);
            out.put("codeHash", codeHash);
            out.put("deployTxHash", deployTxHash);
            state.put("registryId", out.getLong("id"));
            state.put("registryRole", out.getString("role"));
            state.put("registryAction", out.getString("action"));
            state.put("registeredAt", java.time.OffsetDateTime.now().toString());
            writeState(statePath, state);
            print(out);
        }
    }

    private static void rollback(Map<String, String> opts) throws Exception {
        String v1Address = requireOpt(opts, "v1-address");
        String groupRaw = opt(opts, "group", envOrOpt(opts, "group", "FISCO_GROUP_ID"));
        int groupId = groupRaw == null || groupRaw.isEmpty() ? 1 : Integer.parseInt(groupRaw);
        try (Connection conn = openDb(opts)) {
            JSONObject out = V2RegistryRegistrar.rollbackToV1(conn, groupId, v1Address);
            out.put("message", "已回滚：V2 记录保留为 READ_ONLY，V1 恢复 ACTIVE_WRITE；FISCO_EVIDENCE_ADDRESS 等 V1 配置保持不变");
            print(out);
        }
    }

    // ------------------------------------------------------------------ revoke doctor

    private static void revokeDoctor(Map<String, String> opts) throws Exception {
        String statePath = requireOpt(opts, "state");
        JSONObject state = readState(statePath);
        String pubKeyFile = requireOpt(opts, "pubkey-file");
        List<String> lines = Files.readAllLines(Paths.get(pubKeyFile), StandardCharsets.UTF_8);
        List<String> keys = V2GovernanceOps.parseDoctorKeyLines(lines);
        if (keys.size() != 1) {
            throw new IllegalArgumentException("--pubkey-file 必须恰好包含一个医生公钥（实际 " + keys.size() + " 个）");
        }
        String pubKey = keys.get(0);
        String ownerHex = env("FISCO_OWNER_PRIVATE_KEY");
        if (ownerHex == null || ownerHex.trim().isEmpty()) {
            throw new IllegalStateException("请通过环境变量 FISCO_OWNER_PRIVATE_KEY 提供 owner 私钥");
        }
        int groupId = state.getIntValue("groupId") > 0 ? state.getIntValue("groupId") : 1;
        String address = state.getString("contractAddress");
        BcosSDK sdk = null;
        try {
            sdk = openSdk(opts);
            Client client = sdk.getClient(groupId);
            CryptoKeyPair ownerKey = V2GovernanceOps.ownerKeyPairFromHex(ownerHex, new CryptoSuite(CryptoType.ECDSA_TYPE));
            String txHash = V2GovernanceOps.revokeDoctorKey(client, ownerKey, address, pubKey);
            MedicalEvidenceV2 v2 = MedicalEvidenceV2.load(address, client, ownerKey);
            if (Boolean.TRUE.equals(v2.isDoctorKeyRegistered(pubKey))) {
                throw new IllegalStateException("吊销后 isDoctorKeyRegistered 仍为 true");
            }
            String fp = shortSha(pubKey);
            state.put("revokedPubKeySha256", fp);
            if (txHash != null) {
                state.put("revokeTxHash", txHash);
            }
            state.put("revokedAt", java.time.OffsetDateTime.now().toString());
            writeState(statePath, state);
            JSONObject out = new JSONObject();
            out.put("contractAddress", address);
            out.put("revokedPubKeySha256", fp);
            out.put("revokeTxHash", txHash);
            out.put("alreadyRevoked", txHash == null);
            out.put("isDoctorKeyRegistered", v2.isDoctorKeyRegistered(pubKey));
            print(out);
        } finally {
            if (sdk != null) {
                sdk.stopAll();
            }
        }
    }

    private static void print(JSONObject out) {
        java.io.PrintStream sink = outputSink != null ? outputSink : System.out;
        sink.println(out.toJSONString());
    }

    private static volatile java.io.PrintStream outputSink;

    static void setOutputSink(java.io.PrintStream sink) {
        outputSink = sink;
    }
}
