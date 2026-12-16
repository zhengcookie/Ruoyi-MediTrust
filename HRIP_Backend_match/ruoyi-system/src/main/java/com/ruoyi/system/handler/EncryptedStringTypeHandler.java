package com.ruoyi.system.handler;

import com.ruoyi.common.utils.spring.SpringUtils;
import com.ruoyi.system.service.MedicalRecordCryptoService;
import org.apache.ibatis.type.BaseTypeHandler;
import org.apache.ibatis.type.JdbcType;
import org.apache.ibatis.type.MappedJdbcTypes;
import org.apache.ibatis.type.MappedTypes;

import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

/**
 * #86 病历敏感文本字段透明加解密。
 * 写库：明文 -> ENC:v1:...；读库：ENC:v1:... -> 明文。明文/NULL 原样透传（兼容旧行/幂等迁移）。
 */
@MappedTypes(String.class)
@MappedJdbcTypes({JdbcType.VARCHAR, JdbcType.LONGVARCHAR, JdbcType.CLOB})
public class EncryptedStringTypeHandler extends BaseTypeHandler<String> {

    @Override
    public void setNonNullParameter(PreparedStatement ps, int i, String parameter, JdbcType jdbcType) throws SQLException {
        ps.setString(i, encrypt(parameter));
    }

    @Override
    public String getNullableResult(ResultSet rs, String columnName) throws SQLException {
        return decrypt(rs.getString(columnName));
    }

    @Override
    public String getNullableResult(ResultSet rs, int columnIndex) throws SQLException {
        return decrypt(rs.getString(columnIndex));
    }

    @Override
    public String getNullableResult(CallableStatement cs, int columnIndex) throws SQLException {
        return decrypt(cs.getString(columnIndex));
    }

    private String encrypt(String plain) {
        MedicalRecordCryptoService crypto = SpringUtils.getBean(MedicalRecordCryptoService.class);
        return crypto.encrypt(plain);
    }

    private String decrypt(String value) {
        if (value == null) {
            return null;
        }
        if (!value.startsWith(MedicalRecordCryptoService.PREFIX)) {
            return value;
        }
        try {
            MedicalRecordCryptoService crypto = SpringUtils.getBean(MedicalRecordCryptoService.class);
            return crypto.decrypt(value);
        } catch (RuntimeException e) {
            throw new IllegalStateException("病历字段解密失败：密钥错误或密文损坏", e);
        }
    }
}
