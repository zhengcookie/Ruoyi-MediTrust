package com.ruoyi.system.handler;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.TypeReference;
import com.ruoyi.system.domain.MedicalRecordDiagnosis;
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
 * NULL 保持 NULL（旧病历未迁移）；空列表保持 []（新草稿）。
 */
@MappedTypes(List.class)
@MappedJdbcTypes({JdbcType.VARCHAR, JdbcType.LONGVARCHAR, JdbcType.OTHER})
public class MedicalDiagnosisListTypeHandler extends BaseTypeHandler<List<MedicalRecordDiagnosis>> {

    private static final TypeReference<List<MedicalRecordDiagnosis>> TYPE =
            new TypeReference<List<MedicalRecordDiagnosis>>() { };

    @Override
    public void setNonNullParameter(PreparedStatement ps, int i, List<MedicalRecordDiagnosis> parameter, JdbcType jdbcType)
            throws SQLException {
        ps.setString(i, JSON.toJSONString(parameter));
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
        return JSON.parseObject(trimmed, TYPE);
    }
}
