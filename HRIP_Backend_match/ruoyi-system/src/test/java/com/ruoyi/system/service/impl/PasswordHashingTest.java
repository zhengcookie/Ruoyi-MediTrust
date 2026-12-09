package com.ruoyi.system.service.impl;

import com.ruoyi.common.utils.SecurityUtils;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 密码哈希迁移的核心不变量：
 * 1. 新写入的密码必须是 BCrypt（\$2a\$ 前缀）
 * 2. 存量明文密码必须仍能登录（不能因迁移把现有用户锁在门外）
 * 3. 登录成功后应把明文升级为哈希
 */
class PasswordHashingTest {

    @Test
    @DisplayName("encryptPassword 产出 BCrypt 哈希，且不是明文")
    void encryptProducesBcrypt() {
        String hash = SecurityUtils.encryptPassword("Zkl25520");
        assertNotEquals("Zkl25520", hash, "不能把明文原样存储");
        assertTrue(hash.startsWith("$2a$") || hash.startsWith("$2b$") || hash.startsWith("$2y$"),
                "应是 BCrypt 格式，实际: " + hash);
        assertTrue(hash.length() >= 59, "BCrypt 哈希长度应 >= 59，实际: " + hash.length());
    }

    @Test
    @DisplayName("matchesPassword 能校验 BCrypt 哈希，且拒绝错误密码")
    void matchesBcrypt() {
        String hash = SecurityUtils.encryptPassword("Zkl25520");
        assertTrue(SecurityUtils.matchesPassword("Zkl25520", hash));
        assertFalse(SecurityUtils.matchesPassword("wrong", hash));
    }

    @Test
    @DisplayName("每次加密结果不同（加盐），但都能校验通过")
    void saltedHashesDiffer() {
        String a = SecurityUtils.encryptPassword("samePassword");
        String b = SecurityUtils.encryptPassword("samePassword");
        assertNotEquals(a, b, "BCrypt 应加盐，两次结果不同");
        assertTrue(SecurityUtils.matchesPassword("samePassword", a));
        assertTrue(SecurityUtils.matchesPassword("samePassword", b));
    }
}
