package com.ruoyi.system.service.impl;

import com.alibaba.fastjson2.JSON;
import com.ruoyi.system.service.DoctorSignatureService;
import com.ruoyi.system.service.MedicalRecordCanonicalizer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

/**
 * #105：deploy/local-demo/seed-demo.sql 的一致性契约（无需数据库，CI 可跑）。
 *
 * <p>种子脚本此前从未被执行过：INSERT 列清单与 schema 漂移（appointments 的
 * appointment_time/registration_fee 不存在、NOT NULL 的 patient/doctor 未给值），
 * 哈希与签名常量也对不上快照。这里把四件事固化成断言：
 * 列必须存在于仓库 schema、NOT NULL 无默认值的列必须给值、快照哈希与写死哈希一致、
 * 签名能用写死的公钥验过、演示账号密码能用写死的 BCrypt 哈希匹配。
 */
class DemoSeedSqlTest {

    private static final String SEED = "deploy/local-demo/seed-demo.sql";
    private static final Pattern SNAPSHOT = Pattern.compile("\\{[^{}]*\"appointmentId\"[^{}]*\\}");
    private static final Pattern SIGNATURE = Pattern.compile("MEU[A-Za-z0-9+/]{40,}={0,2}");
    private static final Pattern PUBLIC_KEY = Pattern.compile("MFkw[A-Za-z0-9+/]{40,}={0,2}");

    @Test
    @DisplayName("种子快照的 canonical JSON、content_hash 与 doctor_signature 三者一致")
    void seededRecordHashAndSignatureAreConsistent() throws Exception {
        String seed = read(SEED);
        Matcher snapshotMatcher = SNAPSHOT.matcher(seed);
        assertTrue(snapshotMatcher.find(), "种子缺少病历快照 JSON");
        String snapshot = snapshotMatcher.group();

        Map<String, Object> parsed = JSON.parseObject(snapshot, Map.class);
        assertEquals(snapshot, MedicalRecordCanonicalizer.canonicalJson(parsed),
                "快照必须就是 canonical JSON（键序/转义一致），否则验真重算必然不一致");
        String hash = MedicalRecordCanonicalizer.sha256Hex(parsed);
        assertEquals(3, count(seed, hash),
                "medical_record.content_hash / version.content_hash / evidence.content_hash 必须都是同一个哈希");

        Set<String> signatures = distinct(SIGNATURE, seed);
        assertEquals(1, signatures.size(), "版本行与存证行的签名必须一致，实际=" + signatures);
        Set<String> publicKeys = distinct(PUBLIC_KEY, seed);
        assertEquals(1, publicKeys.size(), "种子公钥必须唯一，实际=" + publicKeys);

        DoctorSignatureService signatureService = new DoctorSignatureService();
        assertTrue(signatureService.verify(hash, signatures.iterator().next(), publicKeys.iterator().next()),
                "写死的签名必须能用写死的公钥验过（签名对象为 content_hash 的 UTF-8 字节）");
    }

    @Test
    @DisplayName("三个演示账号的 BCrypt 哈希匹配 RUNBOOK 记载的密码")
    void demoPasswordsMatchDocumentedCredentials() throws Exception {
        String seed = read(SEED);
        BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
        Map<String, String> documented = new LinkedHashMap<String, String>();
        documented.put("DemoPatient@2026", "demo_patient");
        documented.put("DemoDoctor@2026", "demo_doctor");
        documented.put("DemoAdmin@2026", "demo_admin");
        for (Map.Entry<String, String> entry : documented.entrySet()) {
            String hash = bcryptHashFor(seed, entry.getValue());
            assertNotNull(hash, "种子缺少 " + entry.getValue() + " 的密码哈希");
            assertTrue(encoder.matches(entry.getKey(), hash),
                    entry.getValue() + " 的哈希匹配不上 RUNBOOK 记载的密码 " + entry.getKey());
        }
    }

    @Test
    @DisplayName("种子的 INSERT 列都存在，且 NOT NULL 无默认值的列都给了值")
    void seedColumnsExistInSchemaAndCoverRequiredColumns() throws Exception {
        Map<String, Map<String, Column>> schema = schemaModel();
        String seed = read(SEED);

        Matcher insert = Pattern.compile("INSERT INTO\\s+`?(\\w+)`?\\s*\\(([^)]*)\\)", Pattern.DOTALL).matcher(seed);
        Set<String> tables = new LinkedHashSet<String>();
        while (insert.find()) {
            String table = insert.group(1);
            tables.add(table);
            Map<String, Column> columns = schema.get(table);
            // 仓库没有这些表的建表脚本（info / medical_* / med_* 来自维护者的库基线，README 已说明），
            // 只有仓库里有 DDL 的表才能在这里做列校验；其余由 deploy/local-demo/verify-seed.bat 在真实库上跑。
            if (columns == null) {
                continue;
            }
            for (String raw : insert.group(2).split(",")) {
                String column = raw.trim().replace("`", "");
                assertTrue(columns.containsKey(column),
                        "种子往 " + table + " 写了 schema 里不存在的列 " + column);
            }
        }

        // 回归点：appointments 的 patient / doctor 是 NOT NULL 且无默认值，种子必须显式给值。
        Map<String, Column> appointments = schema.get("appointments");
        assertNotNull(appointments, "schema 里找不到 appointments");
        Set<String> inserted = insertedColumns(seed, "appointments");
        for (Map.Entry<String, Column> entry : appointments.entrySet()) {
            Column column = entry.getValue();
            if (column.notNull && !column.hasDefault && !column.autoIncrement) {
                assertTrue(inserted.contains(entry.getKey()),
                        "appointments." + entry.getKey() + " 是 NOT NULL 且无默认值，种子的 INSERT 必须给值");
            }
        }
        assertTrue(tables.contains("appointments"), "种子必须写 appointments，否则 10 步 smoke 第 6 步无数据");
    }

    // ---------------------------------------------------------------- helpers

    private static Set<String> insertedColumns(String seed, String table) {
        Matcher m = Pattern.compile("INSERT INTO\\s+`?" + table + "`?\\s*\\(([^)]*)\\)", Pattern.DOTALL).matcher(seed);
        Set<String> columns = new LinkedHashSet<String>();
        assertTrue(m.find(), "种子缺少 " + table + " 的 INSERT");
        for (String raw : m.group(1).split(",")) {
            columns.add(raw.trim().replace("`", ""));
        }
        return columns;
    }

    private static String bcryptHashFor(String seed, String userName) {
        int at = seed.indexOf("'" + userName + "'");
        if (at < 0) {
            return null;
        }
        Matcher hash = Pattern.compile("\\$2[aby]\\$\\d\\d\\$[./A-Za-z0-9]{53}").matcher(seed);
        return hash.find(at) ? hash.group() : null;
    }

    private static int count(String text, String needle) {
        int n = 0;
        for (int i = text.indexOf(needle); i >= 0; i = text.indexOf(needle, i + needle.length())) {
            n++;
        }
        return n;
    }

    private static Set<String> distinct(Pattern pattern, String text) {
        Set<String> values = new LinkedHashSet<String>();
        Matcher m = pattern.matcher(text);
        while (m.find()) {
            values.add(m.group());
        }
        return values;
    }

    private static Path repoRoot() {
        Path dir = Paths.get(System.getProperty("user.dir")).toAbsolutePath();
        for (int i = 0; i < 6 && dir != null; i++, dir = dir.getParent()) {
            if (Files.isRegularFile(dir.resolve(SEED))) {
                return dir;
            }
        }
        fail("找不到仓库根（缺 " + SEED + "）");
        return null;
    }

    private static String read(String relative) throws Exception {
        Path path = repoRoot().resolve(relative.replace('\\', '/'));
        return new String(Files.readAllBytes(path), StandardCharsets.UTF_8);
    }

    private static final class Column {
        final boolean notNull;
        final boolean hasDefault;
        final boolean autoIncrement;

        Column(boolean notNull, boolean hasDefault, boolean autoIncrement) {
            this.notNull = notNull;
            this.hasDefault = hasDefault;
            this.autoIncrement = autoIncrement;
        }
    }

    /** 从仓库 SQL（基线 + upgrade_t*.sql）推导表结构：列名 -> NOT NULL / DEFAULT / AUTO_INCREMENT。 */
    private static Map<String, Map<String, Column>> schemaModel() throws Exception {
        Path sqlDir = repoRoot().resolve("HRIP_Backend_match/sql");
        StringBuilder all = new StringBuilder();
        List<Path> files = new ArrayList<Path>();
        files.add(sqlDir.resolve("ry_20231130.sql"));
        files.add(sqlDir.resolve("meditrust-chain.sql"));
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(sqlDir, "upgrade_*.sql")) {
            for (Path p : stream) {
                files.add(p);
            }
        }
        for (Path file : files) {
            if (Files.isRegularFile(file)) {
                all.append(new String(Files.readAllBytes(file), StandardCharsets.UTF_8)).append('\n');
            }
        }

        Map<String, Map<String, Column>> schema = new HashMap<String, Map<String, Column>>();
        Matcher create = Pattern.compile("CREATE TABLE\\s+(?:IF NOT EXISTS\\s+)?`?(\\w+)`?\\s*\\((.*?)\\n\\)\\s*ENGINE",
                Pattern.DOTALL | Pattern.CASE_INSENSITIVE).matcher(all);
        Set<String> keywords = new HashSet<String>(Arrays.asList(
                "PRIMARY", "UNIQUE", "KEY", "INDEX", "CONSTRAINT", "FOREIGN", "FULLTEXT", "SPATIAL"));
        while (create.find()) {
            String table = create.group(1);
            Map<String, Column> columns = new LinkedHashMap<String, Column>();
            for (String line : create.group(2).split("\\r?\\n")) {
                Matcher column = Pattern.compile("^\\s*`?([A-Za-z_]\\w*)`?\\s+(.+)$").matcher(line);
                if (!column.matches() || keywords.contains(column.group(1).toUpperCase())) {
                    continue;
                }
                String type = column.group(2);
                String upper = type.toUpperCase();
                columns.put(column.group(1), new Column(upper.contains("NOT NULL"), upper.contains("DEFAULT"),
                        upper.contains("AUTO_INCREMENT")));
            }
            schema.put(table, columns);
        }

        Matcher call = Pattern.compile("med_add_column_if_missing\\(\\s*'([\\w]+)'\\s*,\\s*'([\\w]+)'\\s*,\\s*'((?:[^']|'')*)'").matcher(all);
        while (call.find()) {
            String type = call.group(3).replace("''", "'");
            String upper = type.toUpperCase();
            Map<String, Column> columns = schema.get(call.group(1));
            if (columns != null) {
                columns.put(call.group(2), new Column(upper.contains("NOT NULL"), upper.contains("DEFAULT"),
                        upper.contains("AUTO_INCREMENT")));
            }
        }

        Matcher alter = Pattern.compile("ALTER TABLE\\s+`?(\\w+)`?\\s+ADD\\s+(?:COLUMN\\s+)?`?(\\w+)`?\\s+([^;\\n]+)",
                Pattern.CASE_INSENSITIVE).matcher(all);
        while (alter.find()) {
            String upper = alter.group(3).toUpperCase();
            Map<String, Column> columns = schema.get(alter.group(1));
            if (columns != null) {
                columns.put(alter.group(2), new Column(upper.contains("NOT NULL"), upper.contains("DEFAULT"),
                        upper.contains("AUTO_INCREMENT")));
            }
        }
        return schema;
    }
}