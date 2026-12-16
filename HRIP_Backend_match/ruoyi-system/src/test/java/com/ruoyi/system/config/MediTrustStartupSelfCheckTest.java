package com.ruoyi.system.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class MediTrustStartupSelfCheckTest {

    private MediTrustStartupSelfCheck newCheck(Map<String, String> values) {
        MediTrustStartupSelfCheck c = new MediTrustStartupSelfCheck();
        c.setFailFast(true);
        c.setLocalDemoMode(Boolean.parseBoolean(values.getOrDefault("demo", "false")));
        c.setDbUrl(values.getOrDefault("dbUrl", "jdbc:mysql://localhost:3306/meditrust"));
        c.setDbUsername(values.getOrDefault("dbUser", "root"));
        c.setDbPassword(values.getOrDefault("dbPass", "secret"));
        c.setFiscoNodeList(values.getOrDefault("nodeList", "127.0.0.1:20200"));
        c.setFiscoCertPath(values.getOrDefault("certPath", "some/cert"));
        c.setFiscoEvidenceAddress(values.getOrDefault("evidenceAddr", "0xabc"));
        c.setSignMasterKey(values.getOrDefault("signKey", "0123456789abcdef0123456789abcdef"));
        c.setRecordKey(values.getOrDefault("recordKey", "0123456789abcdef0123456789abcdef"));
        c.setMailUsername(values.getOrDefault("mailUser", "demo@qq.com"));
        c.setMailPassword(values.getOrDefault("mailPass", "auth-code"));
        c.setExposeVerificationCode(Boolean.parseBoolean(values.getOrDefault("expose", "false")));
        return c;
    }

    @Test
    @DisplayName("非local-demo配置齐全时自检通过")
    void passesWhenAllPresent() {
        assertDoesNotThrow(() -> newCheck(new HashMap<String, String>()).check());
    }

    @Test
    @DisplayName("缺少必需项时一次性列出所有缺失项")
    void reportsMissingItems() {
        Map<String, String> v = new HashMap<String, String>();
        v.put("dbPass", "");
        v.put("signKey", "");
        v.put("recordKey", "");
        v.put("nodeList", " ");
        v.put("evidenceAddr", "");
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> newCheck(v).check());
        String msg = e.getMessage();
        assertTrue(msg.contains("DB_PASSWORD"), msg);
        assertTrue(msg.contains("MEDITRUST_SIGN_MASTER_KEY"), msg);
        assertTrue(msg.contains("MEDITRUST_RECORD_KEY"), msg);
        assertTrue(msg.contains("fisco.nodeList"), msg);
        assertTrue(msg.contains("FISCO_EVIDENCE_ADDRESS"), msg);
    }

    @Test
    @DisplayName("非 local-demo 且邮件未配置时 fail-closed（启动自检报缺失）")
    void nonLocalDemoRequiresMailConfig() {
        Map<String, String> v = new HashMap<String, String>();
        v.put("demo", "false");
        v.put("mailUser", "");
        v.put("mailPass", "");
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> newCheck(v).check());
        assertTrue(e.getMessage().contains("MAIL_USERNAME") || e.getMessage().contains("MAIL_PASSWORD"), e.getMessage());
    }

    @Test
    @DisplayName("local-demo 模式下允许不配置邮件（验证码不真实发送）")
    void localDemoAllowsMissingMail() {
        Map<String, String> v = new HashMap<String, String>();
        v.put("demo", "true");
        v.put("mailUser", "");
        v.put("mailPass", "");
        assertDoesNotThrow(() -> newCheck(v).check());
    }

    @Test
    @DisplayName("非 local-demo 禁止开启验证码回传")
    void nonLocalDemoCannotExposeVerificationCode() {
        Map<String, String> v = new HashMap<String, String>();
        v.put("demo", "false");
        v.put("expose", "true");
        v.put("mailUser", "u@qq.com");
        v.put("mailPass", "p");
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> newCheck(v).check());
        assertTrue(e.getMessage().contains("expose-verification-code") || e.getMessage().contains("local-demo"), e.getMessage());
    }

    @Test
    @DisplayName("local-demo + 显式回传开关=true 时允许（由调用方控制回传）")
    void localDemoMayExposeWhenExplicit() {
        Map<String, String> v = new HashMap<String, String>();
        v.put("demo", "true");
        v.put("expose", "true");
        assertDoesNotThrow(() -> newCheck(v).check());
    }

    @Test
    @DisplayName("fail-fast 关闭时跳过自检")
    void disabledSkipsCheck() {
        MediTrustStartupSelfCheck c = newCheck(new HashMap<String, String>());
        c.setFailFast(false);
        c.setDbPassword("");
        c.setSignMasterKey("");
        assertDoesNotThrow(c::check);
    }
}
