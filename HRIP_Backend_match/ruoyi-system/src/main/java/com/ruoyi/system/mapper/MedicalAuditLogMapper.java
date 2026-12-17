package com.ruoyi.system.mapper;

import java.util.Date;
import java.util.Collection;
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

    /**
     * 患者/医生「本人相关」审计：可见性过滤与分页都在 SQL 内完成（#84 / P8、P9）。
     *
     * <p>患者：本人操作的记录，或可见动作且 resource 属于本人病历/预约（授权资源取 "->" 前的 record:&lt;id&gt; 归属）。
     * <br>医生：仅 AUTHORIZATION_CHANGE，且为本人操作或 resource 属于本人主治/被授权（含历史）的病历。
     */
    List<MedicalAuditLog> selectMyAuditLogs(@Param("action") String action,
                                            @Param("from") Date from,
                                            @Param("to") Date to,
                                            @Param("maskedActor") String maskedActor,
                                            @Param("role") String role,
                                            @Param("allowedActions") Collection<String> allowedActions,
                                            @Param("recordResources") Collection<String> recordResources,
                                            @Param("appointmentResources") Collection<String> appointmentResources,
                                            @Param("offset") int offset,
                                            @Param("limit") int limit);

    /** 与 selectMyAuditLogs 同口径的过滤总数（total 不再是当前页的条数）。 */
    int countMyAuditLogs(@Param("action") String action,
                         @Param("from") Date from,
                         @Param("to") Date to,
                         @Param("maskedActor") String maskedActor,
                         @Param("role") String role,
                         @Param("allowedActions") Collection<String> allowedActions,
                         @Param("recordResources") Collection<String> recordResources,
                         @Param("appointmentResources") Collection<String> appointmentResources);
}
