package com.ruoyi.system.service.impl;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * #122 AC4：在内存 H2（MySQL 模式）真实执行历史公钥快照回填 SQL，验证「优先取本版本已确认存证公钥、
 * 不确定的保持未固化且不拿最新档案公钥冒充」以及回填统计、可重复执行。
 */
class T04PubKeyBackfillSqlTest {

    private static final String REAL_TX_A = tx('a');
    private static final String REAL_TX_B = tx('b');
    private static final String REAL_CONTRACT = "0x1111111111111111111111111111111111111111";

    private static String tx(char c) {
        StringBuilder sb = new StringBuilder("0x");
        for (int i = 0; i < 64; i++) {
            sb.append(c);
        }
        return sb.toString();
    }

    private static String script() throws Exception {
        Path dir = Paths.get(System.getProperty("user.dir")).toAbsolutePath();
        for (int i = 0; i < 6 && dir != null; i++, dir = dir.getParent()) {
            Path candidate = dir.resolve("HRIP_Backend_match/sql/backfill_t14_record_pubkey_snapshot.sql");
            if (Files.isRegularFile(candidate)) {
                return new String(Files.readAllBytes(candidate), StandardCharsets.UTF_8);
            }
        }
        throw new IllegalStateException("找不到 backfill_t14_record_pubkey_snapshot.sql");
    }

    private static void createSchema(Connection conn) throws SQLException {
        try (Statement st = conn.createStatement()) {
            st.execute("CREATE TABLE medical_record_version ("
                    + "id BIGINT PRIMARY KEY, record_id BIGINT, version_no INT, "
                    + "content_hash VARCHAR(128), doctor_signature VARCHAR(256), signer_pub_key VARCHAR(1000))");
            st.execute("CREATE TABLE medical_record_evidence ("
                    + "id BIGINT PRIMARY KEY, record_id BIGINT, version_no INT, status VARCHAR(20), "
                    + "tx_hash VARCHAR(100), contract_address VARCHAR(100), signer_pub_key VARCHAR(1000), "
                    + "content_hash VARCHAR(128), doctor_signature VARCHAR(256))");
        }
    }

    private static void version(Connection conn, long id, long recordId, String hash, String sig, String pub) throws SQLException {
        try (java.sql.PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO medical_record_version(id, record_id, version_no, content_hash, doctor_signature, signer_pub_key) VALUES (?, ?, 1, ?, ?, ?)")) {
            ps.setLong(1, id);
            ps.setLong(2, recordId);
            ps.setString(3, hash);
            ps.setString(4, sig);
            ps.setString(5, pub);
            ps.executeUpdate();
        }
    }

    private static void evidence(Connection conn, long id, long recordId, String status, String tx, String contract,
                                 String pub, String hash, String sig) throws SQLException {
        try (java.sql.PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO medical_record_evidence(id, record_id, version_no, status, tx_hash, contract_address, signer_pub_key, content_hash, doctor_signature) "
                        + "VALUES (?, ?, 1, ?, ?, ?, ?, ?, ?)")) {
            ps.setLong(1, id);
            ps.setLong(2, recordId);
            ps.setString(3, status);
            ps.setString(4, tx);
            ps.setString(5, contract);
            ps.setString(6, pub);
            ps.setString(7, hash);
            ps.setString(8, sig);
            ps.executeUpdate();
        }
    }

    private static void seed(Connection conn) throws SQLException {
        // v1：一条已确认存证（真实回执 + 哈希/签名一致 + 公钥唯一）→ 应回填 PUB_A
        version(conn, 1, 1, "hash-1", "sig-1", null);
        evidence(conn, 101, 1, "EVIDENCED", REAL_TX_A, REAL_CONTRACT, "PUB_A", "hash-1", "sig-1");
        // v2：已固化，即使有存证也不得被改写
        version(conn, 2, 2, "hash-2", "sig-2", "PUB_FIXED");
        evidence(conn, 102, 2, "EVIDENCED", REAL_TX_A, REAL_CONTRACT, "PUB_OTHER", "hash-2", "sig-2");
        // v3：没有存证 → 无法确定
        version(conn, 3, 3, "hash-3", "sig-3", null);
        // v4：存证状态不是 EVIDENCED（未确认）→ 不采用
        version(conn, 4, 4, "hash-4", "sig-4", null);
        evidence(conn, 104, 4, "FAILED", REAL_TX_A, REAL_CONTRACT, "PUB_X", "hash-4", "sig-4");
        // v5：只有演示占位 tx/合约（不是真实链上回执）→ 不采用
        version(conn, 5, 5, "hash-5", "sig-5", null);
        evidence(conn, 105, 5, "EVIDENCED", "demo-local-seed-not-onchain", "demo-local-seed", "PUB_X", "hash-5", "sig-5");
        // v6：同一版本存在两条已确认存证但公钥不唯一 → 不能猜
        version(conn, 6, 6, "hash-6", "sig-6", null);
        evidence(conn, 106, 6, "EVIDENCED", REAL_TX_A, REAL_CONTRACT, "PUB_X", "hash-6", "sig-6");
        evidence(conn, 107, 6, "EVIDENCED", REAL_TX_B, REAL_CONTRACT, "PUB_Y", "hash-6", "sig-6");
        // v7：已确认存证的内容哈希/签名与本地版本不一致（冲突）→ 不回填
        version(conn, 7, 7, "hash-7", "sig-7", null);
        evidence(conn, 108, 7, "EVIDENCED", REAL_TX_A, REAL_CONTRACT, "PUB_X", "hash-other", "sig-7");
        // v8：本地缺 content_hash → 无法确认存证归属
        version(conn, 8, 8, null, "sig-8", null);
        // v9：本地缺 doctor_signature → 无法确认存证归属
        version(conn, 9, 9, "hash-9", null, null);
        // v10：已确认存证但公钥为空 → 不可用
        version(conn, 10, 10, "hash-10", "sig-10", null);
        evidence(conn, 110, 10, "EVIDENCED", REAL_TX_A, REAL_CONTRACT, "   ", "hash-10", "sig-10");
        // v11：tx 不是 0x + 64 hex（截断的假回执）→ 不采用
        version(conn, 11, 11, "hash-11", "sig-11", null);
        evidence(conn, 111, 11, "EVIDENCED", "0x1234", REAL_CONTRACT, "PUB_X", "hash-11", "sig-11");
        // v12：空白快照视为未固化 → 可由已确认存证回填
        version(conn, 12, 12, "hash-12", "sig-12", "   ");
        evidence(conn, 112, 12, "EVIDENCED", REAL_TX_A, REAL_CONTRACT, "PUB_A", "hash-12", "sig-12");
        // v13：同一 (record_id=13, version_no=1) 有两条重复版本行（#118 不加唯一约束，由回填按版本行主键判定）
        // 存证哈希/签名只对上 1301 → 1301 回填 PUB_A；1302 不得借用兄弟行的存证，视为冲突保持未固化
        version(conn, 1301, 13, "hash-13a", "sig-13a", null);
        version(conn, 1302, 13, "hash-13b", "sig-13b", null);
        evidence(conn, 113, 13, "EVIDENCED", REAL_TX_A, REAL_CONTRACT, "PUB_A", "hash-13a", "sig-13a");
    }

    private static String stripComments(String sql) {
        StringBuilder out = new StringBuilder();
        for (String line : sql.split("\r?\n")) {
            String trimmed = line.trim();
            if (trimmed.startsWith("--") || trimmed.isEmpty()) {
                continue;
            }
            out.append(line).append('\n');
        }
        return out.toString();
    }

    /** 执行脚本并返回每个 SELECT 的结果（列名小写 → 值）。 */
    private static List<Map<String, Object>> run(Connection conn, String sql) throws SQLException {
        List<Map<String, Object>> selects = new ArrayList<>();
        String cleaned = stripComments(sql);
        try (Statement st = conn.createStatement()) {
            for (String raw : cleaned.split(";")) {
                String stmt = raw.trim();
                if (stmt.isEmpty()) {
                    continue;
                }
                String upper = stmt.toUpperCase();
                if (upper.startsWith("SET NAMES") || upper.startsWith("USE ")) {
                    continue;
                }
                boolean hasResult = st.execute(stmt);
                if (hasResult) {
                    try (ResultSet rs = st.getResultSet()) {
                        ResultSetMetaData md = rs.getMetaData();
                        List<Map<String, Object>> rows = new ArrayList<>();
                        while (rs.next()) {
                            Map<String, Object> row = new LinkedHashMap<>();
                            for (int i = 1; i <= md.getColumnCount(); i++) {
                                Object val = rs.getObject(i);
                                if (val instanceof BigDecimal) {
                                    val = ((BigDecimal) val).longValue();
                                }
                                row.put(md.getColumnLabel(i).toLowerCase(), val);
                            }
                            rows.add(row);
                        }
                        if (rows.isEmpty()) {
                            Map<String, Object> empty = new HashMap<>();
                            empty.put("__empty__", true);
                            rows.add(empty);
                        }
                        selects.addAll(rows);
                    }
                }
            }
        }
        return selects;
    }

    private static long num(Object v) {
        return ((Number) v).longValue();
    }

    private static String snapshot(Connection conn, long id) throws SQLException {
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT signer_pub_key FROM medical_record_version WHERE id = " + id)) {
            assertTrue(rs.next());
            return rs.getString(1);
        }
    }

    private static void assertUnfixed(Connection conn, long... ids) throws SQLException {
        for (long id : ids) {
            String actual = snapshot(conn, id);
            assertTrue(actual == null || actual.trim().isEmpty(), "版本 " + id + " 必须保持未固化，实际=" + actual);
        }
    }

    @Test
    @DisplayName("#122 AC4: 历史回填只认本版本已确认且一致的存证公钥，不确定的保持 NULL 并输出统计")
    void backfillUsesOnlyConfirmedEvidenceAndReportsStatistics() throws Exception {
        try (Connection conn = DriverManager.getConnection(
                "jdbc:h2:mem:t04_pubkey_backfill;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "")) {
            createSchema(conn);
            seed(conn);
            String sql = script();

            List<Map<String, Object>> first = run(conn, sql);
            assertEquals(1 + 5, first.size(), "应返回回填统计行 + 5 种未固化原因");
            Map<String, Object> stats = first.get(0);
            assertEquals(3L, num(stats.get("backfilled_this_run")), "本次应回填 v1、v12 与 v13a: " + stats);
            assertEquals(14L, num(stats.get("total_versions")));
            assertEquals(4L, num(stats.get("fixed_versions")), "已有固化 v2 + 回填 v1/v12/v13a: " + stats);
            assertEquals(10L, num(stats.get("unfixed_versions")), "不确定的版本必须如实保持未固化: " + stats);

            Map<String, Long> reasons = new HashMap<>();
            for (int i = 1; i < first.size(); i++) {
                reasons.put((String) first.get(i).get("unfixed_reason"), num(first.get(i).get("version_count")));
            }
            assertEquals(1L, reasons.get("MISSING_LOCAL_HASH"), "原因分布: " + reasons);
            assertEquals(1L, reasons.get("MISSING_LOCAL_SIGNATURE"), "原因分布: " + reasons);
            assertEquals(2L, reasons.get("CONFLICTING_EVIDENCE"), "原因分布（v7 + 重复版本行 1302）: " + reasons);
            assertEquals(1L, reasons.get("AMBIGUOUS_PUBLIC_KEY"), "原因分布: " + reasons);
            assertEquals(5L, reasons.get("NO_CONFIRMED_EVIDENCE_OR_PUBLIC_KEY"), "原因分布: " + reasons);

            // 已确认且唯一的存证公钥：一字不差写入快照
            assertEquals("PUB_A", snapshot(conn, 1));
            assertEquals("PUB_A", snapshot(conn, 12), "空白快照视为未固化，可由已确认存证回填");
            assertEquals("PUB_A", snapshot(conn, 1301), "哈希/签名对上存证的重复版本行可回填");
            // 已固化的版本不得被覆盖（即便存证里的公钥不同）
            assertEquals("PUB_FIXED", snapshot(conn, 2));
            // 无法可靠确定的版本如实保持 NULL（未固化），不拿最新档案公钥冒充
            assertUnfixed(conn, 3, 4, 5, 6, 7, 8, 9, 10, 11, 1302);

            // 幂等：再次执行不重复回填、不改变任何快照与统计
            List<Map<String, Object>> second = run(conn, sql);
            Map<String, Object> stats2 = second.get(0);
            assertEquals(0L, num(stats2.get("backfilled_this_run")), "重复执行不应再回填: " + stats2);
            assertEquals(14L, num(stats2.get("total_versions")));
            assertEquals(4L, num(stats2.get("fixed_versions")));
            assertEquals(10L, num(stats2.get("unfixed_versions")));
            assertEquals("PUB_A", snapshot(conn, 1));
            assertEquals("PUB_FIXED", snapshot(conn, 2));
            assertEquals("PUB_A", snapshot(conn, 1301));
            assertUnfixed(conn, 3, 4, 5, 6, 7, 8, 9, 10, 11, 1302);
        }
    }
}
