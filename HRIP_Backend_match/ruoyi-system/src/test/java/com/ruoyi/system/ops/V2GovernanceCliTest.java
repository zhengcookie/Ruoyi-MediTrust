package com.ruoyi.system.ops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

import org.fisco.bcos.sdk.crypto.keypair.CryptoKeyPair;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import com.ruoyi.system.service.blockchain.HotAccountPem;

/** #129：V2 运维 CLI 的本地（不依赖链）子命令单测：口令只走环境变量、幂等不覆盖、输出不含口令/私钥。 */
class V2GovernanceCliTest {

    private static final String PASSWORD = "CorrectHorseBatteryStaple#129";

    @AfterEach
    void tearDown() {
        V2GovernanceCli.setEnvOverride(null);
        V2GovernanceCli.setOutputSink(null);
    }

    private static Map<String, String> envWith(String... kv) {
        Map<String, String> env = new HashMap<String, String>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            env.put(kv[i], kv[i + 1]);
        }
        return env;
    }

    private static String runCli(String... args) throws Exception {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        V2GovernanceCli.setOutputSink(new PrintStream(buf, true, "UTF-8"));
        V2GovernanceCli.run(args);
        return new String(buf.toByteArray(), StandardCharsets.UTF_8).trim();
    }

    @Test
    void generateHotAccountRequiresPasswordEnvAndNeverOverwrites(@TempDir Path tmp) throws Exception {
        Path pem = tmp.resolve("hot-account.pem");
        V2GovernanceCli.setEnvOverride(envWith("FISCO_ACCOUNT_PASSWORD", PASSWORD));

        String first = runCli("generate-hot-account", "--out=" + pem);
        JSONObject firstJson = JSON.parseObject(first);
        assertTrue(firstJson.getBooleanValue("created"));
        String address = firstJson.getString("address");
        assertTrue(address.matches("^0x[0-9a-f]{40}$"), address);
        assertTrue(Files.isRegularFile(pem));
        byte[] before = Files.readAllBytes(pem);
        String pemText = new String(before, StandardCharsets.UTF_8);
        assertTrue(pemText.startsWith(HotAccountPem.ARMOR_BEGIN));
        assertFalse(pemText.contains(PASSWORD));
        assertFalse(first.contains(PASSWORD), "CLI 输出不得含口令");

        // 重复执行：不覆盖、不重新生成，地址保持一致
        String second = runCli("generate-hot-account", "--out=" + pem);
        JSONObject secondJson = JSON.parseObject(second);
        assertFalse(secondJson.getBooleanValue("created"));
        assertEquals(address, secondJson.getString("address"));
        assertTrue(java.util.Arrays.equals(before, Files.readAllBytes(pem)));

        // 已有文件但口令不对：失败关闭，且不改动文件
        V2GovernanceCli.setEnvOverride(envWith("FISCO_ACCOUNT_PASSWORD", "WrongPassword-000"));
        assertThrows(RuntimeException.class, () -> runCli("generate-hot-account", "--out=" + pem));
        assertTrue(java.util.Arrays.equals(before, Files.readAllBytes(pem)));

        // 地址派生：只从 PEM + 环境口令得出
        V2GovernanceCli.setEnvOverride(envWith("FISCO_ACCOUNT_PASSWORD", PASSWORD));
        JSONObject addrJson = JSON.parseObject(runCli("hot-address", "--pem=" + pem));
        assertEquals(address, addrJson.getString("address"));

        // 输出/异常不得泄露口令
        try {
            V2GovernanceCli.setEnvOverride(envWith("FISCO_ACCOUNT_PASSWORD", "WrongPassword-000"));
            runCli("hot-address", "--pem=" + pem);
        } catch (RuntimeException e) {
            assertFalse(String.valueOf(e.getMessage()).contains("WrongPassword-000"));
        }
    }

    @Test
    void generateHotAccountFailsClosedWithoutPasswordEnv(@TempDir Path tmp) throws Exception {
        Path pem = tmp.resolve("hot.pem");
        V2GovernanceCli.setEnvOverride(new HashMap<String, String>());
        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> runCli("generate-hot-account", "--out=" + pem));
        assertTrue(ex.getMessage().contains("FISCO_ACCOUNT_PASSWORD"), ex.getMessage());
        assertFalse(Files.exists(pem));

        // 口令不能通过命令行参数偷渡
        V2GovernanceCli.setEnvOverride(new HashMap<String, String>());
        assertThrows(RuntimeException.class, () -> runCli("generate-hot-account", "--out=" + pem, "--password=" + PASSWORD));
        assertFalse(Files.exists(pem));
    }

    @Test
    void generateHotAccountRejectsShortPassword(@TempDir Path tmp) throws Exception {
        Path pem = tmp.resolve("short.pem");
        V2GovernanceCli.setEnvOverride(envWith("FISCO_ACCOUNT_PASSWORD", "short"));
        assertThrows(RuntimeException.class, () -> runCli("generate-hot-account", "--out=" + pem));
        assertFalse(Files.exists(pem));
    }

    @Test
    void generatedKeyDecryptsToSameAddressAndIsNotLegacy(@TempDir Path tmp) throws Exception {
        Path pem = tmp.resolve("hot.pem");
        V2GovernanceCli.setEnvOverride(envWith("FISCO_ACCOUNT_PASSWORD", PASSWORD));
        JSONObject json = JSON.parseObject(runCli("generate-hot-account", "--out=" + pem));
        CryptoKeyPair kp = HotAccountPem.loadKeyPair(pem, PASSWORD.toCharArray());
        assertEquals(json.getString("address"), V2GovernanceOps.normalizeAddress(kp.getAddress()));
        assertFalse(HotAccountPem.isLeakedAddress(kp.getAddress()));
        // 解密后的私钥十六进制绝不出现在输出或文件里
        assertFalse(json.toJSONString().contains(kp.getHexPrivateKey()));
        String pemText = new String(Files.readAllBytes(pem), StandardCharsets.UTF_8);
        assertFalse(pemText.contains(kp.getHexPrivateKey()));
    }

    @Test
    void deployFailsClosedWithoutOwnerKeyEnv(@TempDir Path tmp) throws Exception {
        Path state = tmp.resolve("v2-state.json");
        V2GovernanceCli.setEnvOverride(new HashMap<String, String>());
        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> runCli("deploy", "--state=" + state));
        assertTrue(ex.getMessage().contains("FISCO_OWNER_PRIVATE_KEY"), ex.getMessage());
        assertFalse(Files.exists(state));
    }

    @Test
    void deployIsIdempotentWhenStateFileAlreadyExists(@TempDir Path tmp) throws Exception {
        Path state = tmp.resolve("v2-state.json");
        Files.write(state, ("{\"contractAddress\":\"0x1234\",\"deployTxHash\":\"0xabc\",\"groupId\":1}").getBytes(StandardCharsets.UTF_8));
        V2GovernanceCli.setEnvOverride(new HashMap<String, String>());
        JSONObject out = JSON.parseObject(runCli("deploy", "--state=" + state));
        assertFalse(out.getBooleanValue("deployed"));
        assertEquals("0x1234", out.getString("contractAddress"));
    }

    @Test
    void registerRequiresJdbcUrlAndDoesNotTouchDbWithoutIt(@TempDir Path tmp) throws Exception {
        Path state = tmp.resolve("v2-state.json");
        Files.write(state, ("{\"contractAddress\":\"0x1234\",\"codeHash\":\"0x00\",\"deployTxHash\":\"0xabc\",\"groupId\":1}").getBytes(StandardCharsets.UTF_8));
        V2GovernanceCli.setEnvOverride(new HashMap<String, String>());
        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> runCli("register", "--state=" + state));
        assertTrue(ex.getMessage().contains("DB_URL") || ex.getMessage().contains("jdbc-url"), ex.getMessage());
    }

    @Test
    void governRequiresHotPemAndPassword(@TempDir Path tmp) throws Exception {
        Path state = tmp.resolve("v2-state.json");
        Files.write(state, ("{\"contractAddress\":\"0x1234\",\"groupId\":1}").getBytes(StandardCharsets.UTF_8));
        V2GovernanceCli.setEnvOverride(envWith("FISCO_OWNER_PRIVATE_KEY", "11".repeat(32)));
        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> runCli("govern", "--state=" + state));
        assertTrue(ex.getMessage().contains("FISCO_ACCOUNT_FILE_PATH") || ex.getMessage().contains("热账户 PEM"), ex.getMessage());
    }

    @Test
    void statusNeverPrintsSecrets(@TempDir Path tmp) throws Exception {
        Path state = tmp.resolve("v2-state.json");
        Files.write(state, ("{\"contractAddress\":\"0xabcd\",\"groupId\":1,\"ownerAddress\":\"0x1111\",\"hotAccountAddress\":\"0x2222\",\"doctorKeysTotal\":3,\"registryRole\":\"PREPARING\",\"ownerPrivateKey\":\"SHOULD_NOT_APPEAR\"}")
                .getBytes(StandardCharsets.UTF_8));
        V2GovernanceCli.setEnvOverride(new HashMap<String, String>());
        String out = runCli("status", "--state=" + state);
        JSONObject json = JSON.parseObject(out);
        assertEquals("0xabcd", json.getString("contractAddress"));
        assertEquals("PREPARING", json.getString("registryRole"));
        assertEquals(3, json.getIntValue("doctorKeysTotal"));
        assertFalse(out.contains("SHOULD_NOT_APPEAR"));
    }
}
