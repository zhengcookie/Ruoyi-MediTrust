package com.ruoyi.system.service.impl;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.*;

/** 评审 S1/P8/P9/P10 的 SQL 契约（无需数据库）：身份列、过滤下推、幂等 DDL。 */
class SqlContractTest {

    private static String resource(String name) throws Exception {
        try (InputStream in = SqlContractTest.class.getResourceAsStream(name)) {
            assertNotNull(in, "缺少资源 " + name);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static String sql(String name) throws Exception {
        Path dir = Paths.get(System.getProperty("user.dir")).toAbsolutePath();
        // 统一分隔符：调用方可能用 Windows 反斜杠（如 ..\deploy\...），在 Linux CI 上会被当成单个文件名。
        Path relative = Paths.get(name.replace('\\', '/'));
        for (int i = 0; i < 5 && dir != null; i++, dir = dir.getParent()) {
            // sql/ 下的脚本按模块相对路径找；带 .. 的路径（如种子脚本）同时按工作目录及仓库根解析。
            Path[] bases = {
                dir.resolve("sql"),
                dir,
                dir.resolve("HRIP_Backend_match").resolve("sql"),
                dir.resolve("HRIP_Backend_match")
            };
            for (Path base : bases) {
                Path candidate = base.resolve(relative).normalize();
                if (Files.isRegularFile(candidate)) {
                    return new String(Files.readAllBytes(candidate), StandardCharsets.UTF_8);
                }
            }
        }
        fail("找不到 " + name);
        return "";
    }

    @Test
    @DisplayName("S1: 授权读取/撤销/有效记录查询一律按 doctor_sys_user_id，插入与更新写入三个 sys_user_id 列")
    void authorizationMapperUsesSysUserId() throws Exception {
        String xml = resource("/mapper/system/MedicalRecordAuthorizationMapper.xml");
        assertFalse(xml.contains("doctor_id = #{doctorSysUserId}"), "不得把 sys_user_id 绑到历史 info_id 列");
        assertEquals(5, count(xml, "doctor_sys_user_id = #{doctorSysUserId}"),
                "selectActive / selectAuthorizedRecordIds / selectRecordIdsByDoctorSysUserId / revoke 均须按 sys 列");
        String insert = xml.substring(xml.indexOf("<insert id=\"insertAuthorization\""), xml.indexOf("</insert>"));
        assertTrue(insert.contains("patient_sys_user_id") && insert.contains("doctor_sys_user_id")
                && insert.contains("granted_by_sys_user_id"));
        String update = xml.substring(xml.indexOf("<update id=\"updateAuthorization\""), xml.indexOf("</update>"));
        assertTrue(update.contains("doctor_sys_user_id = #{doctorSysUserId}"));
        assertTrue(update.contains("granted_by_sys_user_id = #{grantedBySysUserId}"));
    }

    @Test
    @DisplayName("P8/P9: 本人审计过滤、COUNT 与分页在 SQL 完成；医生授权关系包含历史撤销/过期记录")
    void auditFilteringIsPushedDown() throws Exception {
        String xml = resource("/mapper/system/MedicalAuditLogMapper.xml");
        assertTrue(xml.contains("<select id=\"selectMyAuditLogs\""));
        assertTrue(xml.contains("<select id=\"countMyAuditLogs\""));
        assertTrue(xml.contains("SUBSTRING_INDEX(resource, '-&gt;', 1)"));
        assertTrue(xml.contains("limit #{offset}, #{limit}"));
        assertFalse(xml.contains("limit 0, 500") || xml.toLowerCase().contains("limit 500"), "旧的前 500 行截断必须移除");
        // live 冒烟曾发现患者分支生成 "... IN (...) 1 = 0" 缺 OR 的语法错误：每个资源条件都必须自带 OR，
        // 且可变条件不能以悬空的 OR 结尾（否则「只有预约」或「两个集合都空」时拼出 OR OR / AND (OR ...)）。
        int otherwiseStart = xml.indexOf("<otherwise>");
        assertTrue(otherwiseStart > 0, "缺少患者/医生 else 分支");
        String otherwise = xml.substring(otherwiseStart, xml.indexOf("</otherwise>", otherwiseStart));
        assertTrue(java.util.regex.Pattern.compile("(?s)AND\\s*\\(\\s*1\\s*=\\s*0\\s*<if").matcher(otherwise).find(),
                "患者资源条件块必须以 1 = 0 起头，后续条件各自带 OR");
        assertFalse(java.util.regex.Pattern.compile("(?m)^\\s*OR\\s*$").matcher(otherwise).find(),
                "不得留下单独成行的悬空 OR");
        int orResourceIn = 0;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("OR\\s+resource\\s+IN").matcher(otherwise);
        while (m.find()) {
            orResourceIn++;
        }
        assertEquals(2, orResourceIn, "预约资源与病历资源两处 resource IN 都必须以 OR 连接");
        String auth = resource("/mapper/system/MedicalRecordAuthorizationMapper.xml");
        int start = auth.indexOf("selectRecordIdsByDoctorSysUserId");
        assertTrue(start > 0);
        String fragment = auth.substring(start, auth.indexOf("</select>", start));
        assertFalse(fragment.contains("status ="), "医生审计范围应包含历史 ACTIVE/REVOKED/EXPIRED 授权");
    }

    @Test
    @DisplayName("P10/P2: t5 幂等把 canonical_version 收紧为 INT NOT NULL DEFAULT 1，并新增 version.template_version")
    void upgradeT5TightensCanonicalVersionAndAddsTemplateVersion() throws Exception {
        String t5 = sql("upgrade_t5_diagnosis_v2.sql");
        assertTrue(t5.contains("MODIFY COLUMN `canonical_version` INT NOT NULL DEFAULT 1"));
        assertTrue(t5.contains("COLUMN_NAME = 'canonical_version'"));
        assertTrue(t5.contains("TABLE_NAME = 'medical_record_version'"));
        assertTrue(t5.contains("ADD COLUMN `template_version`"));
        String rb = sql("rollback_t5_diagnosis_v2.sql");
        assertTrue(rb.contains("template_version"));
    }

    @Test
    @DisplayName("S1: t11 为幂等增量升级（加列/加索引前查 information_schema），并回填 sys_user_id")
    void upgradeT11IsIdempotentAdditive() throws Exception {
        String t11 = sql("upgrade_t11_authorization_identity.sql");
        for (String col : new String[]{"patient_sys_user_id", "doctor_sys_user_id", "granted_by_sys_user_id"}) {
            assertTrue(t11.contains("ADD COLUMN `" + col + "` BIGINT NULL"), "缺列 " + col);
        }
        assertTrue(t11.contains("information_schema.COLUMNS"));
        assertTrue(t11.contains("information_schema.STATISTICS"));
        assertTrue(t11.contains("JOIN medical_user_profile"));
        assertFalse(t11.toUpperCase().contains("DROP TABLE") || t11.toUpperCase().contains("DROP COLUMN"));
        assertFalse(t11.toUpperCase().contains("TRUNCATE"));
    }

    @Test
    @DisplayName("S4: 演示种子只写真实存在的 medical_record.update_time，不再写 updated_at")
    void seedUsesUpdateTimeColumn() throws Exception {
        String seed = sql("..\\deploy\\local-demo\\seed-demo.sql");
        int start = seed.indexOf("INSERT INTO medical_record");
        assertTrue(start > 0);
        String insert = seed.substring(start, seed.indexOf(";", start));
        assertTrue(insert.contains("update_time"));
        assertFalse(insert.contains("updated_at"), "medical_record 没有 updated_at 列");
        assertTrue(seed.contains("patient_sys_user_id") && seed.contains("doctor_sys_user_id"));
    }

    @Test
    @DisplayName("#82: t12 以 information_schema 守卫把 sys_user.user_name 加宽到 VARCHAR(50)，幂等且不破坏数据")
    void upgradeT12WidensUserNameForLongEmail() throws Exception {
        String t12 = sql("upgrade_t12_register_login_email.sql");
        assertTrue(t12.contains("SET NAMES utf8mb4"), "脚本须声明 utf8mb4");
        assertTrue(t12.contains("USE meditrust"), "脚本面向已有 meditrust 库");
        assertTrue(t12.contains("information_schema.COLUMNS"), "列宽判断须查 information_schema");
        assertTrue(t12.contains("CHARACTER_MAXIMUM_LENGTH"), "以实际列宽判断，而不是盲目 ALTER");
        assertTrue(t12.contains("@user_name_len < 50"), "只加宽窄于 50 的列，已 >= 50 不重复 DDL");
        assertTrue(t12.contains("MODIFY COLUMN `user_name` VARCHAR(50)")
                        && t12.contains("NOT NULL COMMENT ''用户账号''"),
                "保持 NOT NULL 与列语义，只加宽到 50");
        assertTrue(t12.contains("CHARACTER SET ") && t12.contains("COLLATE "),
                "MODIFY COLUMN 必须显式带出列原字符集/排序规则，否则会套表默认值改变比较语义");
        assertTrue(t12.contains("'DO 0'"), "条件不满足时退化为无操作，保证可重复执行");
        for (String destructive : new String[]{"DROP ", "TRUNCATE", "UPDATE ", "DELETE "}) {
            assertFalse(t12.toUpperCase().contains(destructive), "迁移不得包含 " + destructive.trim());
        }
        String upper = t12.toUpperCase();
        assertFalse(upper.contains("VARCHAR(30)"), "迁移不得把列改窄");
    }

    @Test
    @DisplayName("#82: 基线建库脚本 sys_user.user_name 为 varchar(50)，与 50 字符邮箱登录名一致")
    void baseSchemaAllowsFiftyCharacterLoginName() throws Exception {
        String base = sql("ry_20231130.sql");
        int start = base.indexOf("create table sys_user");
        assertTrue(start > 0, "缺少 sys_user 建表语句");
        String create = base.substring(start, base.indexOf(";", start));
        assertTrue(create.contains("user_name         varchar(50)     not null"),
                "新环境建库也必须是 VARCHAR(50)，否则长邮箱注册仍被截断");
        assertTrue(create.contains("email             varchar(50)"), "email 列保持 50");
    }

    @Test
    @DisplayName("#120: t13 合约登记表/留痕表幂等增量升级，无破坏旧列、不加 UNIQUE(record_id,version_no)，登记在升级链并附幂等回滚")
    void upgradeT13ContractRegistryIsIdempotentAndRegistered() throws Exception {
        String t13 = sql("upgrade_t13_contract_registry.sql");
        String upper = t13.toUpperCase();
        assertTrue(t13.contains("SET NAMES utf8mb4"));
        assertTrue(t13.contains("CREATE TABLE IF NOT EXISTS medical_contract_registry"));
        assertTrue(t13.contains("CREATE TABLE IF NOT EXISTS medical_record_anchor_history"));
        assertTrue(t13.contains("uk_contract_active_write_group"), "DB 层兜底同群组最多一条 ACTIVE_WRITE");
        assertTrue(t13.contains("information_schema.COLUMNS") && t13.contains("information_schema.STATISTICS"));
        for (String col : new String[]{"anchor_contract_id", "anchor_contract_address", "group_id", "chain_tx_status",
                "pending_tx_hash", "retry_count", "next_retry_at", "fail_code"}) {
            assertTrue(t13.contains("COLUMN_NAME = '" + col + "'"), "缺列守卫 " + col);
        }
        assertFalse(upper.contains("DROP ") || upper.contains("TRUNCATE") || upper.contains("DELETE "), "升级脚本不得删表/删列/删行");
        assertFalse(upper.contains("ADD UNIQUE") || upper.contains("ADD CONSTRAINT"), "T02 阶段 evidence 表不加新的 UNIQUE 约束");

        String rb = sql("rollback_t13_contract_registry.sql");
        String rbUpper = rb.toUpperCase();
        assertTrue(rb.contains("information_schema.COLUMNS") && rb.contains("'DO 0'"));
        for (String col : new String[]{"anchor_contract_id", "anchor_contract_address", "group_id", "chain_tx_status",
                "pending_tx_hash", "retry_count", "next_retry_at", "fail_code"}) {
            assertTrue(rb.contains("DROP COLUMN `" + col + "`"), "回滚脚本缺列 " + col);
        }
        assertFalse(rbUpper.contains("DROP COLUMN `CONTRACT_ADDRESS`") || rbUpper.contains("DROP COLUMN `TX_HASH`"),
                "回滚只撤增量列，绝不碰历史原列");

        java.nio.file.Path root = findRepoRoot();
        String initDb = java.nio.file.Files.readString(root.resolve("packaging/desktop/scripts/init-db.sh"));
        String applySeeds = java.nio.file.Files.readString(root.resolve("packaging/desktop/apply-new-seeds.sh"));
        assertTrue(initDb.contains("upgrade_t13_contract_registry.sql"), "init-db.sh 必须登记 t13");
        assertTrue(applySeeds.contains("upgrade_t13_contract_registry.sql"), "apply-new-seeds.sh 必须登记 t13");
    }

    @Test
    @DisplayName("#122: t14 版本签署公钥快照列幂等增量升级、只增可空列、附幂等回滚并登记在升级链")
    void upgradeT14RecordPubkeySnapshotIsIdempotentAndRegistered() throws Exception {
        String t14 = sql("upgrade_t14_record_pubkey_snapshot.sql");
        String upper = t14.toUpperCase();
        assertTrue(t14.contains("SET NAMES utf8mb4"));
        assertTrue(t14.contains("information_schema.COLUMNS"), "缺列守卫");
        assertTrue(t14.contains("TABLE_NAME = 'medical_record_version'") && t14.contains("COLUMN_NAME = 'signer_pub_key'"));
        assertTrue(t14.contains("ADD COLUMN `signer_pub_key` TEXT NULL"), "只新增可空列，历史版本保持 NULL 未固化");
        assertTrue(t14.contains("'DO 0'"), "列已存在时退化为 DO 0，可重复执行");
        assertTrue(t14.contains("PREPARE stmt FROM @ddl") && t14.contains("EXECUTE stmt") && t14.contains("DEALLOCATE PREPARE stmt"));
        assertFalse(upper.contains("DROP ") || upper.contains("TRUNCATE") || upper.contains("DELETE ") || upper.contains("UPDATE "),
                "升级脚本不得删改历史版本/签名/存证数据");
        assertFalse(upper.contains("medical_user_profile"), "升级脚本不得读取医生档案最新公钥");

        String rb = sql("rollback_t14_record_pubkey_snapshot.sql");
        assertTrue(rb.contains("information_schema.COLUMNS") && rb.contains("'DO 0'"));
        assertTrue(rb.contains("DROP COLUMN `signer_pub_key`"));
        assertFalse(rb.toUpperCase().contains("DROP COLUMN `CONTENT_HASH`") || rb.toUpperCase().contains("DROP COLUMN `DOCTOR_SIGNATURE`"),
                "回滚只撤增量列，绝不碰历史原列");

        String backfill = sql("backfill_t14_record_pubkey_snapshot.sql");
        assertTrue(backfill.contains("medical_record_evidence"), "回填只从本版本存证取公钥");
        assertTrue(backfill.contains("status = 'EVIDENCED'"), "只认已确认存证");
        assertTrue(backfill.contains("demo-local-seed-not-onchain") && backfill.contains("demo-local-seed"), "演示占位回执不算已确认存证");
        assertTrue(backfill.contains("backfilled_this_run") && backfill.contains("fixed_versions") && backfill.contains("unfixed_versions"),
                "回填后必须输出可确定/未确定统计");
        assertFalse(backfill.toUpperCase().contains("MEDICAL_USER_PROFILE"), "回填绝不拿医生档案最新公钥冒充");
        assertFalse(backfill.toUpperCase().contains("UPDATE MEDICAL_RECORD_EVIDENCE") || backfill.toUpperCase().contains("UPDATE MEDICAL_USER_PROFILE"),
                "回填只写版本快照列，不改存证或医生档案");

        java.nio.file.Path root = findRepoRoot();
        String initDb = java.nio.file.Files.readString(root.resolve("packaging/desktop/scripts/init-db.sh"));
        String applySeeds = java.nio.file.Files.readString(root.resolve("packaging/desktop/apply-new-seeds.sh"));
        assertTrue(initDb.contains("upgrade_t14_record_pubkey_snapshot.sql"), "init-db.sh 必须登记 t14");
        assertTrue(applySeeds.contains("upgrade_t14_record_pubkey_snapshot.sql"), "apply-new-seeds.sh 必须登记 t14");
        String runbook = java.nio.file.Files.readString(root.resolve("deploy/local-demo/RUNBOOK.md"));
        assertTrue(runbook.contains("upgrade_t14_record_pubkey_snapshot.sql") && runbook.contains("backfill_t14_record_pubkey_snapshot.sql"),
                "RUNBOOK 必须说明 t14 升级与回填脚本");
    }

    @Test
    @DisplayName("#125: t15 审计操作者身份列幂等增量升级、只增可空列、附幂等回滚并登记在升级链")
    void upgradeT15AuditActorIdentityIsIdempotentAndRegistered() throws Exception {
        String t15 = sql("upgrade_t15_audit_actor_identity.sql");
        String upper = t15.toUpperCase();
        assertTrue(t15.contains("SET NAMES utf8mb4"));
        assertTrue(t15.contains("information_schema.COLUMNS"), "缺列守卫");
        assertTrue(t15.contains("TABLE_NAME = 'medical_audit_log'") && t15.contains("COLUMN_NAME = 'actor_sys_user_id'"));
        assertTrue(t15.contains("ADD COLUMN `actor_sys_user_id` BIGINT NULL"), "只新增可空身份列，历史审计行保持 NULL 不猜身份");
        assertTrue(t15.contains("'DO 0'"), "列已存在时退化为 DO 0，可重复执行");
        assertTrue(t15.contains("PREPARE stmt FROM @ddl") && t15.contains("EXECUTE stmt") && t15.contains("DEALLOCATE PREPARE stmt"));
        assertFalse(upper.contains("DROP ") || upper.contains("TRUNCATE") || upper.contains("DELETE ") || upper.contains("UPDATE "),
                "升级脚本不得删改历史审计行");
        assertFalse(upper.contains("ADD UNIQUE") || upper.contains("ADD INDEX") || upper.contains("ADD KEY") || upper.contains("ADD CONSTRAINT"), "本阶段不加唯一约束");
        String rb = sql("rollback_t15_audit_actor_identity.sql");
        assertTrue(rb.contains("information_schema.COLUMNS") && rb.contains("'DO 0'"));
        assertTrue(rb.contains("DROP COLUMN `actor_sys_user_id`"));
        assertFalse(rb.toUpperCase().contains("DROP COLUMN `ACTOR`") || rb.toUpperCase().contains("DROP COLUMN `RESULT`") || rb.toUpperCase().contains("DROP COLUMN `RESOURCE`"),
                "回滚只撤增量身份列，绝不碰原有审计证据列");
        java.nio.file.Path root = findRepoRoot();
        String initDb = java.nio.file.Files.readString(root.resolve("packaging/desktop/scripts/init-db.sh"));
        String applySeeds = java.nio.file.Files.readString(root.resolve("packaging/desktop/apply-new-seeds.sh"));
        assertTrue(initDb.contains("upgrade_t15_audit_actor_identity.sql"), "init-db.sh 必须登记 t15");
        assertTrue(applySeeds.contains("upgrade_t15_audit_actor_identity.sql"), "apply-new-seeds.sh 必须登记 t15");
        String runbook = Files.readString(root.resolve("deploy/local-demo/RUNBOOK.md"));
        assertTrue(runbook.contains("upgrade_t15_audit_actor_identity.sql") && runbook.contains("rollback_t15_audit_actor_identity.sql"),
                "RUNBOOK 必须说明 t15 升级与回滚脚本");
        String xml = resource("/mapper/system/MedicalAuditLogMapper.xml");
        int doctorBranch = xml.indexOf("<when test=\"role == 'doctor'\">");
        String doctor = xml.substring(doctorBranch, xml.indexOf("</when>", doctorBranch));
        assertTrue(doctor.contains("actor_sys_user_id = #{actorSysUserId}"), "医生自己的 SIGN/EVIDENCE 必须按认证主体匹配，不能按可碰撞脱敏名");
        assertTrue(xml.contains("actor_sys_user_id, role, resource, operation, result, created_at") && xml.contains("#{actorSysUserId}"), "新审计写入认证主体身份");
    }

    private static java.nio.file.Path findRepoRoot() {
        java.nio.file.Path dir = java.nio.file.Paths.get(System.getProperty("user.dir")).toAbsolutePath();
        for (int i = 0; i < 6 && dir != null; i++, dir = dir.getParent()) {
            if (java.nio.file.Files.exists(dir.resolve("packaging/desktop/scripts/init-db.sh"))) {
                return dir;
            }
        }
        throw new IllegalStateException("找不到仓库根目录");
    }

    private static int count(String haystack, String needle) {
        int n = 0, idx = 0;
        while ((idx = haystack.indexOf(needle, idx)) >= 0) {
            n++;
            idx += needle.length();
        }
        return n;
    }
}
