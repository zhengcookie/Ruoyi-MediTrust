package com.ruoyi.system.service.blockchain;

import com.alibaba.fastjson2.JSONObject;
import com.ruoyi.system.service.MedicalAuditService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/** 在线演示入口守门：关闭时三个入口统一 403 + 审计；开启时不改变普通部署行为。 */
@ExtendWith(MockitoExtension.class)
class OnlineDemoAccessGateTest {

    @Mock private MedicalAuditService auditService;

    @Test
    void disabledGateRejectsAllThreeEntriesWithAudit() {
        OnlineDemoAccessGate gate = new OnlineDemoAccessGate(auditService, false);

        JSONObject register = gate.rejectIfDisabled(OnlineDemoAccessGate.REGISTER);
        assertNotNull(register);
        assertEquals(403, register.getIntValue("code"));
        assertEquals("演示环境已关闭自助注册，请使用提供的演示账号", register.getString("msg"));
        verify(auditService).accessDenied("anonymous", "register", "在线演示已关闭自助注册");

        JSONObject sendCode = gate.rejectIfDisabled(OnlineDemoAccessGate.SEND_CODE);
        assertNotNull(sendCode);
        assertEquals(403, sendCode.getIntValue("code"));
        assertEquals("演示环境已关闭自助注册与找回密码，请使用提供的演示账号", sendCode.getString("msg"));
        verify(auditService).accessDenied("anonymous", "sendCode", "在线演示已关闭验证码发送");

        JSONObject forget = gate.rejectIfDisabled(OnlineDemoAccessGate.FORGET_PASSWORD);
        assertNotNull(forget);
        assertEquals(403, forget.getIntValue("code"));
        assertEquals("演示环境已关闭自助注册与找回密码，请使用提供的演示账号", forget.getString("msg"));
        verify(auditService).accessDenied("anonymous", "forgetPassword", "在线演示已关闭找回密码");
    }

    @Test
    void enabledGateAllowsAndDoesNotAudit() {
        OnlineDemoAccessGate gate = new OnlineDemoAccessGate(auditService, true);
        assertNull(gate.rejectIfDisabled(OnlineDemoAccessGate.REGISTER));
        assertNull(gate.rejectIfDisabled(OnlineDemoAccessGate.SEND_CODE));
        assertNull(gate.rejectIfDisabled(OnlineDemoAccessGate.FORGET_PASSWORD));
        verifyNoInteractions(auditService);
    }

    @Test
    void unknownActionIsRejectedWhenDisabled() {
        OnlineDemoAccessGate gate = new OnlineDemoAccessGate(auditService, false);
        assertThrows(IllegalArgumentException.class, () -> gate.rejectIfDisabled("unknown"));
        verifyNoInteractions(auditService);
    }
}
