package com.ruoyi.system.service;

import javax.annotation.Resource;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.ruoyi.common.utils.StringUtils;
import com.ruoyi.system.domain.MedicalAuditLog;
import com.ruoyi.system.mapper.MedicalAuditLogMapper;

/**
 * 医疗安全审计日志（AUD-01）：登录、改密、敏感数据查看。
 *
 * <p>审计只记录「谁、在什么角色下、对哪类资源、结果如何」，不记录病历正文；
 * 邮箱、姓名、ID 等标识一律脱敏后再落日志，避免审计本身成为泄露渠道。
 *
 * <p>T8 起同时落库到 {@code medical_audit_log}（可查询、可过滤、可分页）：
 * 独立日志文件在容器里会随滚动丢失，且无法按动作/时间做条件检索，
 * 所以选择「结构化落库 + 保留原有 slf4j 输出」双写。
 */
@Service
public class MedicalAuditService {

    private static final Logger appLog = LoggerFactory.getLogger(MedicalAuditService.class);
    private static final Logger auditLog = LoggerFactory.getLogger("MEDICAL_AUDIT");

    public static final String ACTION_RECORD_WRITE = "RECORD_WRITE";
    public static final String ACTION_AUTHORIZATION_CHANGE = "AUTHORIZATION_CHANGE";
    public static final String ACTION_APPOINTMENT_STATUS = "APPOINTMENT_STATUS";
    public static final String ACTION_SENSITIVE_VIEW = "SENSITIVE_VIEW";
    public static final String ACTION_ACCESS_DENIED = "ACCESS_DENIED";
    public static final String RESULT_SUCCESS = "SUCCESS";
    public static final String RESULT_FAILURE = "FAILURE";

    @Resource
    private MedicalAuditLogMapper auditLogMapper;

    public void login(String name, String role, boolean success) {
        String actor = maskName(name);
        String result = success ? "SUCCESS" : "FAILURE";
        auditLog.info("action=LOGIN, actor={}, role={}, result={}", actor, role, result);
        record("LOGIN", actor, role, null, null, result);
    }

    public void passwordReset(String name, boolean success) {
        String actor = maskName(name);
        String result = success ? "SUCCESS" : "FAILURE";
        auditLog.info("action=PASSWORD_RESET, actor={}, result={}", actor, result);
        record("PASSWORD_RESET", actor, null, null, null, result);
    }

    /** 存量明文密码首次登录时自动升级为 BCrypt（迁移记录，避免无痕行为） */
    public void passwordUpgraded(String name) {
        String actor = maskName(name);
        auditLog.warn("action=PASSWORD_UPGRADED, actor={}, result=SUCCESS", actor);
        record("PASSWORD_UPGRADED", actor, null, null, null, "SUCCESS");
    }

    public void sensitiveView(String role, String name, String resource) {
        String actor = maskName(name);
        auditLog.info("action=SENSITIVE_VIEW, actor={}, role={}, resource={}", actor, role, resource);
        record(ACTION_SENSITIVE_VIEW, actor, role, resource, null, RESULT_SUCCESS);
    }

    /**
     * 病历写操作审计（创建/修改/删除/签署/存证）：成功与失败都记录。
     */
    public void recordWrite(String role, String name, String operation, String resource, boolean success) {
        recordWrite(role, name, null, operation, resource, success);
    }

    /** #125：需要按认证主体（而非脱敏姓名）做本人审计可见性时传入 sys_user_id；身份列永不回显。 */
    public void recordWrite(String role, String name, Long actorSysUserId, String operation, String resource, boolean success) {
        String actor = maskName(name);
        String result = success ? RESULT_SUCCESS : RESULT_FAILURE;
        auditLog.info("action=RECORD_WRITE, actor={}, role={}, operation={}, resource={}, result={}",
                actor, role, operation, resource, result);
        record(ACTION_RECORD_WRITE, actor, role, resource, operation, result, actorSysUserId);
    }

    /**
     * 授权变更审计（授权/撤销）：成功与失败都记录，且不再归类为敏感查看。
     */
    public void authorizationChange(String role, String name, String operation, String resource, boolean success) {
        String actor = maskName(name);
        String result = success ? RESULT_SUCCESS : RESULT_FAILURE;
        auditLog.info("action=AUTHORIZATION_CHANGE, actor={}, role={}, operation={}, resource={}, result={}",
                actor, role, operation, resource, result);
        record(ACTION_AUTHORIZATION_CHANGE, actor, role, resource, operation, result);
    }

    /**
     * 预约流程审计（完成/软取消/状态变更）：谁、何时、对哪条预约做了什么。
     * 提供统一动作分类，供后续 #87 复用。
     */
    public void appointmentStatus(String role, String name, String operation, String resource, boolean success) {
        String actor = maskName(name);
        String result = success ? RESULT_SUCCESS : RESULT_FAILURE;
        auditLog.info("action=APPOINTMENT_STATUS, actor={}, role={}, operation={}, resource={}, result={}",
                actor, role, operation, resource, result);
        record(ACTION_APPOINTMENT_STATUS, actor, role, resource, operation, result);
    }

    /**
     * 管理台写操作（机构字典编辑/启停等）：记录「谁、在什么角色下、做了哪个动作、动了哪条资源」。
     *
     * <p>只记资源 ID，不记被改动的具体字段值，避免审计本身成为业务数据的副本。
     */
    public void adminWrite(String role, String name, String action, String resource) {
        String actor = maskName(name);
        auditLog.info("action=ADMIN_WRITE, actor={}, role={}, operation={}, resource={}, result=SUCCESS",
                actor, role, action, resource);
        record("ADMIN_WRITE", actor, role, resource, action, RESULT_SUCCESS);
    }

    public void accessDenied(String role, String name, String resource) {
        String actor = maskName(name);
        auditLog.warn("action=ACCESS_DENIED, actor={}, role={}, resource={}", actor, role, resource);
        record(ACTION_ACCESS_DENIED, actor, role, resource, null, RESULT_FAILURE);
    }

    /**
     * 结构化落库。
     *
     * <p>入参已经是脱敏后的 actor，且 resource 只放业务 ID —— 这里不做任何正文拼装。
     * 落库失败不反向打断业务（审计不该成为业务的单点），但要在应用日志里留一条，
     * 否则「查询页一直空着」会查不出原因。
     */
    private void record(String action, String actor, String role, String resource,
                        String operation, String result) {
        record(action, actor, role, resource, operation, result, null);
    }

    private void record(String action, String actor, String role, String resource,
                        String operation, String result, Long actorSysUserId) {
        try {
            MedicalAuditLog log = new MedicalAuditLog();
            log.setAction(action);
            log.setActor(actor);
            log.setActorSysUserId(actorSysUserId);
            log.setRole(role);
            log.setResource(resource);
            log.setOperation(operation);
            log.setResult(result);
            auditLogMapper.insertLog(log);
        } catch (Exception e) {
            // 只记异常类型，不记原始消息：驱动异常可能把 SQL/参数带出来
            appLog.warn("审计日志落库失败: action={}, error={}", action, e.getClass().getSimpleName());
        }
    }

    /** 姓名脱敏：保留首字符，其余用 * 代替 */
    public static String maskName(String name) {
        if (StringUtils.isEmpty(name)) {
            return "";
        }
        String trimmed = name.trim();
        if (trimmed.length() == 1) {
            return "*";
        }
        return trimmed.charAt(0) + StringUtils.repeat("*", trimmed.length() - 1);
    }

    /** 通用标识脱敏：保留首尾各 2 位 */
    public static String maskIdentifier(String value) {
        if (StringUtils.isEmpty(value)) {
            return "";
        }
        String v = value.trim();
        if (v.length() <= 4) {
            return "****";
        }
        return v.substring(0, 2) + "****" + v.substring(v.length() - 2);
    }
}
