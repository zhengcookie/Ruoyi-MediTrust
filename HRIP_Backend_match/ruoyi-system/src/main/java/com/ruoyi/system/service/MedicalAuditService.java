package com.ruoyi.system.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.ruoyi.common.utils.StringUtils;

/**
 * 医疗安全审计日志（AUD-01）：登录、改密、敏感数据查看。
 *
 * <p>审计只记录「谁、在什么角色下、对哪类资源、结果如何」，不记录病历正文；
 * 邮箱、姓名、ID 等标识一律脱敏后再落日志，避免审计本身成为泄露渠道。
 */
@Service
public class MedicalAuditService {

    private static final Logger auditLog = LoggerFactory.getLogger("MEDICAL_AUDIT");

    public void login(String name, String role, boolean success) {
        auditLog.info("action=LOGIN, actor={}, role={}, result={}",
                maskName(name), role, success ? "SUCCESS" : "FAILURE");
    }

    public void passwordReset(String name, boolean success) {
        auditLog.info("action=PASSWORD_RESET, actor={}, result={}",
                maskName(name), success ? "SUCCESS" : "FAILURE");
    }

    /** 存量明文密码首次登录时自动升级为 BCrypt（迁移记录，避免无痕行为） */
    public void passwordUpgraded(String name) {
        auditLog.warn("action=PASSWORD_UPGRADED, actor={}, result=SUCCESS", maskName(name));
    }

    public void sensitiveView(String role, String name, String resource) {
        auditLog.info("action=SENSITIVE_VIEW, actor={}, role={}, resource={}",
                maskName(name), role, resource);
    }

    /**
     * 管理台写操作（机构字典编辑/启停等）：记录「谁、在什么角色下、做了哪个动作、动了哪条资源」。
     *
     * <p>只记资源 ID，不记被改动的具体字段值，避免审计本身成为业务数据的副本。
     */
    public void adminWrite(String role, String name, String action, String resource) {
        auditLog.info("action=ADMIN_WRITE, actor={}, role={}, operation={}, resource={}, result=SUCCESS",
                maskName(name), role, action, resource);
    }

    public void accessDenied(String role, String name, String resource) {
        auditLog.warn("action=ACCESS_DENIED, actor={}, role={}, resource={}",
                maskName(name), role, resource);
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
