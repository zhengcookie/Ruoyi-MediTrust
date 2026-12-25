package com.ruoyi.system.service.impl;

import com.ruoyi.system.domain.MedicalAuditLog;
import com.ruoyi.system.mapper.MedicalAuditLogMapper;
import com.ruoyi.system.service.MedicalAuditService;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * #125 医生「我的审计」可见性：用真实 MyBatis mapper XML + H2(MySQL 模式) 执行谓词，
 * 而不是只在 Mockito 里断言服务传下去的参数。列表与总数共用同一段 SQL，二者都要验。
 */
public class AuditVisibilitySqlTest {
    private static final String DOCTOR = MedicalAuditService.maskName("王医生");
    private static final String OTHER_DOCTOR = MedicalAuditService.maskName("李医生");
    private static final long SELF_ID = 200L;
    private static final long OTHER_ID = 300L;
    /** 另一位医生同名「王医生」，maskName 后与本人完全相同（王**），但认证主体不同。 */
    private static final String SAME_MASK_OTHER_DOCTOR = MedicalAuditService.maskName("王医生");

    private JdbcDataSource ds;
    private JdbcTemplate jdbc;
    private SqlSession session;
    private MedicalAuditLogMapper mapper;
    private Map<Long, Row> rows;
    private long seq;

    static final class Row {
        private final long id;
        private final String label;
        Row(long id, String label) { this.id = id; this.label = label; }
    }

    public static Timestamp currentTimestamp() { return new Timestamp(System.currentTimeMillis()); }

    /** MySQL SUBSTRING_INDEX(str, delim, count) 在 count=1 时的语义。 */
    public static String substringIndex(String str, String delim, int count) {
        if (str == null || delim == null || delim.isEmpty() || count != 1) return str;
        int idx = str.indexOf(delim);
        return idx < 0 ? str : str.substring(0, idx);
    }

    @BeforeEach
    void setUp() throws Exception {
        ds = new JdbcDataSource();
        ds.setURL("jdbc:h2:mem:audit125_" + System.nanoTime() + ";MODE=MySQL;DB_CLOSE_DELAY=-1");
        ds.setUser("sa");
        jdbc = new JdbcTemplate(ds);
        jdbc.execute("CREATE TABLE medical_audit_log (id BIGINT AUTO_INCREMENT PRIMARY KEY," +
                "action VARCHAR(64), actor VARCHAR(64), actor_sys_user_id BIGINT, role VARCHAR(64), resource VARCHAR(255)," +
                "operation VARCHAR(64), result VARCHAR(32), created_at TIMESTAMP)");
        jdbc.execute("CREATE ALIAS SYSDATE FOR 'com.ruoyi.system.service.impl.AuditVisibilitySqlTest.currentTimestamp'");
        // H2 没有 MySQL 的 SUBSTRING_INDEX；按 MySQL 语义（分隔符出现则取之前部分，否则整个字符串）注册测试别名，
        // 被测 XML 仍是生产原文，不改写 --&gt; 条件。
        jdbc.execute("CREATE ALIAS SUBSTRING_INDEX FOR 'com.ruoyi.system.service.impl.AuditVisibilitySqlTest.substringIndex'");
        SqlSessionFactoryBean factoryBean = new SqlSessionFactoryBean();
        factoryBean.setDataSource(ds);
        factoryBean.setMapperLocations(new PathMatchingResourcePatternResolver()
                .getResources("classpath:mapper/system/MedicalAuditLogMapper.xml"));
        SqlSessionFactory factory = factoryBean.getObject();
        session = factory.openSession(true);
        mapper = session.getMapper(MedicalAuditLogMapper.class);
        rows = new LinkedHashMap<>();
        seed();
    }

    @AfterEach
    void tearDown() {
        if (session != null) session.close();
    }

    private long insert(String label, String action, String actor, Long actorSysUserId, String role, String resource, String op, String result) {
        // 种子数据直接走 JDBC（避免 H2 对 MySQL sysdate()/ifnull 语法差异干扰可见性断言）；
        // 被测对象是真实 MyBatis XML 的 selectMyAuditLogs/countMyAuditLogs。
        long id = ++seq;
        Timestamp createdAt = new Timestamp(1_700_000_000_000L + id * 1000L);
        assertEquals(1, jdbc.update("insert into medical_audit_log(id, action, actor, actor_sys_user_id, role, resource, operation, result, created_at) values (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                id, action, actor, actorSysUserId, role, resource, op, result, createdAt));
        rows.put(id, new Row(id, label));
        return id;
    }

    /** 非 SIGN/EVIDENCE 写动作或历史授权审计的种子行：认证主体身份不属于本次断言重点。 */
    private long insert(String label, String action, String actor, String role, String resource, String op, String result) {
        return insert(label, action, actor, null, role, resource, op, result);
    }

    private long id(String label) {
        for (Row r : rows.values()) if (r.label.equals(label)) return r.id;
        throw new AssertionError("missing fixture " + label);
    }

    private void seed() {
        // 医生本人（认证主体 SELF_ID=200，resource 属于本人主治/历史被授权）
        insert("own-sign-success", "RECORD_WRITE", DOCTOR, SELF_ID, "doctor", "record:77", "SIGN", "SUCCESS");
        insert("own-evidence-success", "RECORD_WRITE", DOCTOR, SELF_ID, "doctor", "record:77", "EVIDENCE", "SUCCESS");
        insert("own-evidence-failure", "RECORD_WRITE", DOCTOR, SELF_ID, "doctor", "record:77", "EVIDENCE", "FAILURE");
        insert("own-historical-evidence", "RECORD_WRITE", DOCTOR, SELF_ID, "doctor", "record:99", "EVIDENCE", "SUCCESS");
        // 他人（另一医生 / 另一姓名掩码）对同一病历的写操作绝不可见
        insert("other-sign-on-my-record", "RECORD_WRITE", OTHER_DOCTOR, OTHER_ID, "doctor", "record:77", "SIGN", "SUCCESS");
        insert("other-evidence-on-my-record", "RECORD_WRITE", OTHER_DOCTOR, OTHER_ID, "doctor", "record:77", "EVIDENCE", "FAILURE");
        insert("other-evidence-on-authorized-record", "RECORD_WRITE", OTHER_DOCTOR, OTHER_ID, "doctor", "record:99", "EVIDENCE", "SUCCESS");
        // 同名碰撞：同叫王医生、脱敏名同为 王**，但认证主体是 OTHER_ID；绝不能因脱敏姓名相同被当成本人审计。
        insert("same-mask-other-sign", "RECORD_WRITE", SAME_MASK_OTHER_DOCTOR, OTHER_ID, "doctor", "record:77", "SIGN", "SUCCESS");
        insert("same-mask-other-evidence", "RECORD_WRITE", SAME_MASK_OTHER_DOCTOR, OTHER_ID, "doctor", "record:99", "EVIDENCE", "FAILURE");
        // 历史未带身份列的 SIGN/EVIDENCE 行（升级 t15 前的旧审计）：actor 恰与本人脱敏名相同也不认作本人。
        insert("legacy-unidentified-sign", "RECORD_WRITE", DOCTOR, null, "doctor", "record:77", "SIGN", "SUCCESS");
        insert("legacy-unidentified-evidence", "RECORD_WRITE", DOCTOR, null, "doctor", "record:99", "EVIDENCE", "SUCCESS");
        // 医生 role 行但认证主体不属于本人（例如管理员代操作/错绑）且脱敏名碰巧相同：仍不可见。
        insert("wrong-identity-reuse-of-own-mask", "RECORD_WRITE", DOCTOR, 999L, "doctor", "record:77", "EVIDENCE", "FAILURE");
        // 医生本人的非 SIGN/EVIDENCE 写操作不可见（不能借 actor 匹配看到 CREATE/UPDATE/DELETE）
        insert("own-create", "RECORD_WRITE", DOCTOR, "doctor", "record:77", "CREATE", "SUCCESS");
        insert("own-update", "RECORD_WRITE", DOCTOR, "doctor", "record:77", "UPDATE", "SUCCESS");
        insert("own-delete", "RECORD_WRITE", DOCTOR, "doctor", "record:77", "DELETE", "SUCCESS");
        // 医生本人对不属于本人资源的病历写操作不可见
        insert("own-sign-foreign-record", "RECORD_WRITE", DOCTOR, SELF_ID, "doctor", "record:88", "SIGN", "SUCCESS");
        insert("own-sign-record-prefix-like", "RECORD_WRITE", DOCTOR, "doctor", "record:770", "SIGN", "SUCCESS");
        // 授权变更保留原口径：本人发起即便无资源；他人发起但属于本人（含历史被授权）病历的仍可见
        insert("own-authorization", "AUTHORIZATION_CHANGE", DOCTOR, "doctor", "record:88->patient:5", "GRANT", "SUCCESS");
        insert("other-authorization-on-my-record", "AUTHORIZATION_CHANGE", "张*", "patient", "record:77->doctor:200", "GRANT", "SUCCESS");
        insert("other-authorization-on-foreign-record", "AUTHORIZATION_CHANGE", "张*", "patient", "record:55->doctor:300", "GRANT", "SUCCESS");
        insert("other-authorization-history-revoked", "AUTHORIZATION_CHANGE", "张*", "patient", "record:99->doctor:200", "REVOKE", "SUCCESS");
        // 其他动作类型（患者/医生的敏感查看、预约等）不进入医生的审计范围
        insert("other-sensitive-view", "SENSITIVE_VIEW", OTHER_DOCTOR, "doctor", "record:77", "VIEW", "SUCCESS");
        insert("own-appointment-change", "APPOINTMENT_STATUS", DOCTOR, "doctor", "appointment:5", "CANCEL", "SUCCESS");
    }

    private List<MedicalAuditLog> query(String action, List<String> records, String... allowed) {
        Set<String> rec = new LinkedHashSet<>(records);
        return mapper.selectMyAuditLogs(action, null, null, DOCTOR, SELF_ID, "doctor", Arrays.asList(allowed), rec,
                Collections.<String>emptyList(), 0, 100);
    }

    private int count(String action, List<String> records, String... allowed) {
        Set<String> rec = new LinkedHashSet<>(records);
        return mapper.countMyAuditLogs(action, null, null, DOCTOR, SELF_ID, "doctor", Arrays.asList(allowed), rec,
                Collections.<String>emptyList());
    }

    private List<String> labels(List<MedicalAuditLog> logs) {
        List<String> out = new ArrayList<>();
        for (MedicalAuditLog l : logs) out.add(rows.get(l.getId()).label);
        return out;
    }

    @Test
    @DisplayName("#125 doctor sees only own SIGN/EVIDENCE record writes, while authorization history stays visible")
    void doctorSeesOwnRecordWritesOnly() {
        List<String> expected = Arrays.asList(
                "other-authorization-history-revoked", "other-authorization-on-my-record", "own-authorization",
                "own-historical-evidence", "own-evidence-failure", "own-evidence-success", "own-sign-success");
        List<String> forbidden = Arrays.asList(
                "other-sign-on-my-record", "other-evidence-on-my-record", "other-evidence-on-authorized-record",
                "own-create", "own-update", "own-delete", "own-sign-foreign-record", "own-sign-record-prefix-like",
                "other-authorization-on-foreign-record", "other-sensitive-view", "own-appointment-change",
                "same-mask-other-sign", "same-mask-other-evidence", "legacy-unidentified-sign", "legacy-unidentified-evidence",
                "wrong-identity-reuse-of-own-mask");
        List<MedicalAuditLog> all = query(null, Arrays.asList("record:77", "record:99"), "AUTHORIZATION_CHANGE", "RECORD_WRITE");
        List<String> got = labels(all);
        assertEquals(expected.size(), got.size(), "实际可见: " + got);
        assertEquals(expected, got, "应按 created_at desc,id desc，且无重复/漏行");
        for (String f : forbidden) assertFalse(got.contains(f), "不应看到 " + f);
        for (MedicalAuditLog l : all) {
            boolean ownWrite = "RECORD_WRITE".equals(l.getAction());
            if (ownWrite) {
                assertEquals(SELF_ID, l.getActorSysUserId(), "写审计按认证主体归属，不看可碰撞的脱敏姓名");
                assertEquals(DOCTOR, l.getActor(), "只看自己的写操作");
                assertTrue("SIGN".equals(l.getOperation()) || "EVIDENCE".equals(l.getOperation()));
                assertTrue(Arrays.asList("record:77", "record:99").contains(l.getResource()));
            }
        }
        assertEquals(expected.size(), count(null, Arrays.asList("record:77", "record:99"), "AUTHORIZATION_CHANGE", "RECORD_WRITE"),
                "总数与列表同谓词，不能泄露隐藏行");
    }

    @Test
    @DisplayName("#125 action filter and pagination operate inside visibility predicate")
    void recordWriteFilterAndPagination() {
        List<MedicalAuditLog> writes = query("RECORD_WRITE", Arrays.asList("record:77", "record:99"), "AUTHORIZATION_CHANGE", "RECORD_WRITE");
        assertEquals(Arrays.asList("own-historical-evidence", "own-evidence-failure", "own-evidence-success", "own-sign-success"), labels(writes));
        assertEquals(4, count("RECORD_WRITE", Arrays.asList("record:77", "record:99"), "AUTHORIZATION_CHANGE", "RECORD_WRITE"));
        Set<String> rec = new LinkedHashSet<>(Arrays.asList("record:77", "record:99"));
        List<String> all = Arrays.asList("AUTHORIZATION_CHANGE", "RECORD_WRITE");
        List<MedicalAuditLog> page2 = mapper.selectMyAuditLogs(null, null, null, DOCTOR, SELF_ID, "doctor", all, rec, Collections.<String>emptyList(), 2, 2);
        assertEquals(Arrays.asList("own-authorization", "own-historical-evidence"), labels(page2));
        List<MedicalAuditLog> page4 = mapper.selectMyAuditLogs(null, null, null, DOCTOR, SELF_ID, "doctor", all, rec, Collections.<String>emptyList(), 6, 2);
        assertEquals(Collections.singletonList("own-sign-success"), labels(page4));
        assertTrue(mapper.selectMyAuditLogs(null, null, null, DOCTOR, SELF_ID, "doctor", all, rec, Collections.<String>emptyList(), 8, 2).isEmpty());
    }

    @Test
    @DisplayName("#125 without own record resources doctor gets no record writes, even own actor ones")
    void noResourcesMeansNoOwnRecordWrites() {
        List<MedicalAuditLog> logs = query(null, Collections.<String>emptyList(), "AUTHORIZATION_CHANGE", "RECORD_WRITE");
        assertEquals(Collections.singletonList("own-authorization"), labels(logs));
        assertEquals(1, count(null, Collections.<String>emptyList(), "AUTHORIZATION_CHANGE", "RECORD_WRITE"));
    }

    @Test
    @DisplayName("#125 RECORD_WRITE action filter keeps only own VISIBLE SIGN/EVIDENCE (not other or foreign)")
    void evidenceActionFilter() {
        List<MedicalAuditLog> logs = query("RECORD_WRITE", Arrays.asList("record:77", "record:99"), "RECORD_WRITE");
        assertEquals(Arrays.asList("own-historical-evidence", "own-evidence-failure", "own-evidence-success", "own-sign-success"), labels(logs));
        assertFalse(labels(logs).contains("other-evidence-on-my-record"));
        assertFalse(labels(logs).contains("other-evidence-on-authorized-record"));
        assertFalse(labels(logs).contains("own-sign-foreign-record"));
    }
}
