package com.ruoyi.system.service.blockchain;

import com.alibaba.fastjson2.JSONObject;
import com.ruoyi.system.service.MedicalAuditService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * 在线演示的公网入口守门：关闭自助注册、发送验证码与找回密码（issue #92）。
 *
 * <p>按 ADR-0001 放在 service/blockchain 缝：拒绝文案与审计只在这里出现一次，
 * {@code BlockServiceImpl} 的 register/sendCode/forgetPassword 只做薄调用。
 * 默认开启（保持普通部署的既有行为），由 {@code meditrust.registration.enabled} 关闭。
 */
@Service
public class OnlineDemoAccessGate {

    public static final String REGISTER = "register";
    public static final String SEND_CODE = "sendCode";
    public static final String FORGET_PASSWORD = "forgetPassword";

    private final MedicalAuditService auditService;
    private final boolean enabled;

    public OnlineDemoAccessGate(MedicalAuditService auditService,
                                @Value("${meditrust.registration.enabled:true}") boolean enabled) {
        this.auditService = auditService;
        this.enabled = enabled;
    }

    /**
     * @return 放行时返回 null；关闭时返回给前端的 403 响应 JSON（并记审计）。
     */
    public JSONObject rejectIfDisabled(String action) {
        if (enabled) {
            return null;
        }
        String msg;
        String auditResource;
        switch (action == null ? "" : action) {
            case REGISTER:
                msg = "演示环境已关闭自助注册，请使用提供的演示账号";
                auditResource = "在线演示已关闭自助注册";
                break;
            case SEND_CODE:
                msg = "演示环境已关闭自助注册与找回密码，请使用提供的演示账号";
                auditResource = "在线演示已关闭验证码发送";
                break;
            case FORGET_PASSWORD:
                msg = "演示环境已关闭自助注册与找回密码，请使用提供的演示账号";
                auditResource = "在线演示已关闭找回密码";
                break;
            default:
                throw new IllegalArgumentException("unknown online-demo access action: " + action);
        }
        auditService.accessDenied("anonymous", action, auditResource);
        JSONObject denied = new JSONObject();
        denied.put("code", 403);
        denied.put("msg", msg);
        return denied;
    }
}
