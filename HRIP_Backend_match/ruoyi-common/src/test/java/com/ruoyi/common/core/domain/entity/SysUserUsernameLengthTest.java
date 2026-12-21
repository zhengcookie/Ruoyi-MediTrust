package com.ruoyi.common.core.domain.entity;

import com.ruoyi.common.constant.UserConstants;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import javax.validation.ConstraintViolation;
import javax.validation.Validation;
import javax.validation.Validator;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/**
 * issue #82：登录名上限从 30 提到 50，与 {@code sys_user.user_name} VARCHAR(50)、
 * {@code sys_user.email} VARCHAR(50) 以及医疗注册「邮箱即登录名」的约定一致。
 * 31-50 字符合法邮箱必须通过 Bean Validation；51 字符必须在入口被拒绝，而不是落库时才炸。
 */
class SysUserUsernameLengthTest {

    private static final Validator VALIDATOR =
            Validation.buildDefaultValidatorFactory().getValidator();

    private static String emailOfLength(int length) {
        String domain = "@example.com";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < length - domain.length(); i++) {
            sb.append('a');
        }
        String email = sb.append(domain).toString();
        assertEquals(length, email.length(), "测试数据长度");
        return email;
    }

    private static Set<String> messagesFor(SysUser user, String property) {
        return VALIDATOR.validate(user).stream()
                .filter(v -> property.equals(v.getPropertyPath().toString()))
                .map(ConstraintViolation::getMessage)
                .collect(Collectors.toSet());
    }

    private static SysUser user(String userName, String email) {
        SysUser user = new SysUser();
        user.setUserName(userName);
        user.setEmail(email);
        user.setNickName("nick");
        return user;
    }

    @Test
    @DisplayName("#82: USERNAME_MAX_LENGTH 与列宽/VARCHAR(50) 对齐为 50")
    void usernameMaxLengthMatchesColumnWidth() {
        assertEquals(2, UserConstants.USERNAME_MIN_LENGTH);
        assertEquals(50, UserConstants.USERNAME_MAX_LENGTH, "user_name 已加宽到 VARCHAR(50)");
        assertEquals(50, UserConstants.EMAIL_MAX_LENGTH, "邮箱上限与 sys_user.email 列宽一致");
    }

    @Test
    @DisplayName("#82: 50 字符登录名/邮箱通过 @Size，51 字符被明确拒绝")
    void fiftyCharacterAddressIsValidAndFiftyOneIsNot() {
        String fifty = emailOfLength(50);
        SysUser ok = user(fifty, fifty);
        assertTrue(messagesFor(ok, "userName").isEmpty(), "50 字符登录名不应违规: " + messagesFor(ok, "userName"));
        assertTrue(messagesFor(ok, "email").isEmpty(), "50 字符邮箱不应违规: " + messagesFor(ok, "email"));

        String fiftyOne = emailOfLength(51);
        SysUser tooLong = user(fiftyOne, fiftyOne);
        assertEquals(java.util.Collections.singleton("用户账号长度不能超过50个字符"),
                messagesFor(tooLong, "userName"));
        assertEquals(java.util.Collections.singleton("邮箱长度不能超过50个字符"),
                messagesFor(tooLong, "email"));
    }

    @Test
    @DisplayName("#82: 31 字符邮箱跨过旧 30 上限，Bean Validation 放行")
    void thirtyOneCharacterAddressCrossesOldLimit() {
        String email = emailOfLength(31);
        SysUser user = user(email, email);
        assertTrue(messagesFor(user, "userName").isEmpty(), "31 字符邮箱曾是失败边界: " + messagesFor(user, "userName"));
    }
}
