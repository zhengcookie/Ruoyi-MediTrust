package com.ruoyi.system.mapper;

import java.util.Date;
import java.util.List;

import org.apache.ibatis.annotations.Param;

import com.ruoyi.system.domain.MedicalAuditLog;

/** 医疗安全审计日志数据层（T8） */
public interface MedicalAuditLogMapper {

    int insertLog(MedicalAuditLog log);

    /**
     * 条件查询（动作 / 操作者 / 时间范围），按时间倒序。
     *
     * <p>actor 走模糊匹配：查询页拿到的是脱敏后的值，管理员按前缀也能检索。
     */
    List<MedicalAuditLog> selectLogList(@Param("action") String action,
                                        @Param("actor") String actor,
                                        @Param("from") Date from,
                                        @Param("to") Date to,
                                        @Param("offset") int offset,
                                        @Param("limit") int limit);

    int countLogs(@Param("action") String action,
                  @Param("actor") String actor,
                  @Param("from") Date from,
                  @Param("to") Date to);
}
