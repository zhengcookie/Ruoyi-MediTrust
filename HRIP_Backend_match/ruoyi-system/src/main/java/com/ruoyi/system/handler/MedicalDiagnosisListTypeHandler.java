package com.ruoyi.system.handler;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.TypeReference;
import com.ruoyi.common.utils.spring.SpringUtils;
import com.ruoyi.system.domain.MedicalRecordDiagnosis;
import com.ruoyi.system.service.MedicalRecordCryptoService;
import org.apache.ibatis.type.BaseTypeHandler;
import org.apache.ibatis.type.JdbcType;
import org.apache.ibatis.type.MappedJdbcTypes;
import org.apache.ibatis.type.MappedTypes;

import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;

/**
 * #85 medical_record.diagnoses <-> List<MedicalRecordDiagnosis> JSON 映射。
 * NULL 保持 NULL（旧病历未迁移）；空列表保持 []（新草稿语义）但落库为密文 JSON 字符串标量。
 *
 * <p>#86：写库前自动加密为 JSON 字符串标量 "ENC:v1:..."（合法 JSON，兼容 MySQL JSON 列）；
 * 读库时识别密文标量后透明解密。旧明文 JSON 数组仍可读取（迁移前兼容）。
 */
@MappedTypes(List.class)
@MappedJdbcTypes({JdbcType.VARCHAR, JdbcType.LONGVARCHAR, JdbcType.OTHER})
public class MedicalDiagnosisListTypeHandler extends BaseTypeHandler<List<MedicalRecordDiagnosis>> {

    private static final TypeReference<List<MedicalRecordDiagnosis>> TYPE =
            new TypeReference<List<MedicalRecordDiagnosis>>() { };

    @Override
    public void setNonNullParameter(PreparedStatement ps, int i, List<MedicalRecordDiagnosis> parameter, JdbcType jdbcType)
            throws SQLException {
        String plainJson = JSON.toJSONString(parameter);
        ps.setString(i, JSON.toJSONString(encrypt(plainJson)));
    }

    @Override
    public List<MedicalRecordDiagnosis> getNullableResult(ResultSet rs, String columnName) throws SQLException {
        return parse(rs.getString(columnName));
    }

    @Override
    public List<MedicalRecordDiagnosis> getNullableResult(ResultSet rs, int columnIndex) throws SQLException {
        return parse(rs.getString(columnIndex));
    }

    @Override
    public List<MedicalRecordDiagnosis> getNullableResult(CallableStatement cs, int columnIndex) throws SQLException {
        return parse(cs.getString(columnIndex));
    }

    private List<MedicalRecordDiagnosis> parse(String json) {
        if (json == null) {
            return null;
        }
        String trimmed = json.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        // #86: encrypted JSON string scalar "ENC:v1:..."
        if (trimmed.startsWith("\"")) {
            try {
                Object v = JSON.parse(trimmed);
                if (v instanceof String) {
                    String s = (String) v;
                    if (s.startsWith(MedicalRecordCryptoService.PREFIX)) {
                        return parseList(decrypt(s));
                    }
                    // unexpected plain string scalar: try parsing content
                    return parseList(s);
                }
            } catch (RuntimeException e) {
                // fall through to legacy parse
            }
        }
        if (trimmed.startsWith(MedicalRecordCryptoService.PREFIX)) {
            return parseList(decrypt(trimmed));
        }
        // Legacy plaintext JSON array
        return parseList(trimmed);
    }

    private List<MedicalRecordDiagnosis> parseList(String json) {
        if (json == null) {
            return null;
        }
        String trimmed = json.trim();
        if (trimmed.isEmpty() || "null".equals(trimmed)) {
            return null;
        }
        return JSON.parseObject(trimmed, TYPE);
    }

    private String encrypt(String plainJson) {
        MedicalRecordCryptoService crypto = SpringUtils.getBean(MedicalRecordCryptoService.class);
        return crypto.encrypt(plainJson);
    }

    private String decrypt(String encrypted) {
        try {
            MedicalRecordCryptoService crypto = SpringUtils.getBean(MedicalRecordCryptoService.class);
            return crypto.decrypt(encrypted);
        } catch (RuntimeException e) {
            throw new IllegalStateException("病历诊断解密失败：密钥错误或密文损坏", e);
        }
    }
}
