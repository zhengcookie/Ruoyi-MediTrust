package com.ruoyi.system.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Map;

/**
 * #86 存量病历明文 -> ENC:v1 幂等迁移。默认关闭，仅在显式开启时执行。
 * 只改密文字段，不改 content_hash / doctor_signature / evidence 状态 / 版本号。
 */
@Component
@ConditionalOnProperty(name = "meditrust.record.migrate", havingValue = "true")
public class MedicalRecordEncryptionMigrator implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(MedicalRecordEncryptionMigrator.class);

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private MedicalRecordCryptoService cryptoService;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Override
    public void run(ApplicationArguments args) {
        // S3：run() → migrate() 是自调用，@Transactional 不经过 Spring 代理，实际不会开启事务；
        // 这里用 TransactionTemplate 显式包住整次迁移，任一步失败整体回滚，避免「病历已改、版本未改」的撕裂状态。
        TransactionTemplate transactionTemplate = new TransactionTemplate(transactionManager);
        MigrationResult result = transactionTemplate.execute(status -> migrate());
        log.info("[record-migrate] completed: {}", result);
    }

    /** 直接经过代理调用时仍受 @Transactional 保护；启动入口 run() 走 TransactionTemplate。 */
    @Transactional(rollbackFor = Exception.class)
    public MigrationResult migrate() {
        MigrationResult r = new MigrationResult();
        migrateMedicalRecords(r);
        migrateMedicalRecordVersions(r);
        return r;
    }

    private void migrateMedicalRecords(MigrationResult r) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT id, registration_info, past_medical_history, current_medical_history, diagnoses FROM medical_record");
        for (Map<String, Object> row : rows) {
            Long id = ((Number) row.get("id")).longValue();
            String reg = asString(row.get("registration_info"));
            String past = asString(row.get("past_medical_history"));
            String cur = asString(row.get("current_medical_history"));
            String diag = asString(row.get("diagnoses"));

            boolean need = needsEncrypt(reg) || needsEncrypt(past) || needsEncrypt(cur) || needsEncryptDiagnosis(diag);
            if (!need) {
                r.recordSkipped++;
                continue;
            }
            String encReg = encryptIfNeeded(reg);
            String encPast = encryptIfNeeded(past);
            String encCur = encryptIfNeeded(cur);
            String encDiag = encryptDiagnosisIfNeeded(diag);
            jdbcTemplate.update(
                    "UPDATE medical_record SET registration_info=?, past_medical_history=?, current_medical_history=?, diagnoses=? WHERE id=?",
                    encReg, encPast, encCur, encDiag, id);
            r.recordEncrypted++;
        }
    }

    private void migrateMedicalRecordVersions(MigrationResult r) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT id, snapshot FROM medical_record_version");
        for (Map<String, Object> row : rows) {
            Long id = ((Number) row.get("id")).longValue();
            String snapshot = asString(row.get("snapshot"));
            if (!needsEncrypt(snapshot)) {
                r.versionSkipped++;
                continue;
            }
            jdbcTemplate.update("UPDATE medical_record_version SET snapshot=? WHERE id=?",
                    cryptoService.encrypt(snapshot), id);
            r.versionEncrypted++;
        }
    }

    private String asString(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof byte[]) {
            return new String((byte[]) value, java.nio.charset.StandardCharsets.UTF_8);
        }
        return String.valueOf(value);
    }

    private boolean needsEncrypt(String value) {
        return value != null && !cryptoService.isEncrypted(value);
    }

    private boolean needsEncryptDiagnosis(String raw) {
        if (raw == null) {
            return false;
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty() || "null".equalsIgnoreCase(trimmed)) {
            return false;
        }
        // encrypted form is a JSON string scalar "ENC:v1:..."
        if (trimmed.startsWith("\"" + MedicalRecordCryptoService.PREFIX)) {
            return false;
        }
        if (trimmed.startsWith(MedicalRecordCryptoService.PREFIX)) {
            return false;
        }
        // plaintext JSON array/object (including []) needs encryption
        return true;
    }

    private String encryptIfNeeded(String value) {
        if (value == null || cryptoService.isEncrypted(value)) {
            return value;
        }
        return cryptoService.encrypt(value);
    }

    /**
     * diagnoses 列：明文 JSON 数组 -> 加密为 JSON 字符串标量 "ENC:v1:..."（与 TypeHandler 一致）。
     */
    private String encryptDiagnosisIfNeeded(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty() || "null".equalsIgnoreCase(trimmed)) {
            return raw;
        }
        if (trimmed.startsWith("\"" + MedicalRecordCryptoService.PREFIX) || trimmed.startsWith(MedicalRecordCryptoService.PREFIX)) {
            return raw;
        }
        // keep JSON semantics by encrypting the JSON text as a whole
        return toJsonStringScalar(cryptoService.encrypt(trimmed));
    }

    private String toJsonStringScalar(String value) {
        // minimal JSON string escaping
        StringBuilder sb = new StringBuilder();
        sb.append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default:
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
            }
        }
        sb.append('"');
        return sb.toString();
    }

    public static class MigrationResult {
        public int recordEncrypted;
        public int recordSkipped;
        public int versionEncrypted;
        public int versionSkipped;

        @Override
        public String toString() {
            return "MigrationResult{recordEncrypted=" + recordEncrypted
                    + ", recordSkipped=" + recordSkipped
                    + ", versionEncrypted=" + versionEncrypted
                    + ", versionSkipped=" + versionSkipped + '}';
        }
    }
}
