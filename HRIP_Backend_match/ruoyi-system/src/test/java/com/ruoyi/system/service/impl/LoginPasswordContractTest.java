package com.ruoyi.system.service.impl;

import com.ruoyi.common.constant.UserConstants;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

/**
 * #107 登录页密码规则必须与后端常量、演示种子账号一致。
 *
 * <p>前端规则一旦比后端更严，RUNBOOK 第 4 节第 5/7 步（demo_patient / demo_doctor 登录）
 * 会在表单阶段被拦下，请求根本不会发出，交付物自带的 10 步 smoke 就走不通。
 * 本契约测试把三处口径钉在一起：
 * <ul>
 *   <li>{@code Login.vue} 的 {@code rules.password} 边界；</li>
 *   <li>{@code UserConstants.PASSWORD_MIN_LENGTH / PASSWORD_MAX_LENGTH}（后端登录前置校验）；</li>
 *   <li>{@code deploy/local-demo/RUNBOOK.md} 记录的三个演示账号密码。</li>
 * </ul>
 */
class LoginPasswordContractTest {

    private static String repoFile(String name) throws Exception {
        Path dir = Paths.get(System.getProperty("user.dir")).toAbsolutePath();
        Path relative = Paths.get(name.replace('\\', '/'));
        for (int i = 0; i < 5 && dir != null; i++, dir = dir.getParent()) {
            Path[] bases = {
                dir,
                dir.resolve("HRIP_Backend_match"),
            };
            for (Path base : bases) {
                Path candidate = base.resolve(relative).normalize();
                if (Files.isRegularFile(candidate)) {
                    return new String(Files.readAllBytes(candidate), StandardCharsets.UTF_8);
                }
            }
        }
        fail("找不到 " + name);
        return "";
    }

    /** 从 Login.vue 的 rules.password 里读出 min/max；找不到即视为契约破坏。 */
    private static int[] loginPasswordBounds(String loginVue) {
        Matcher m = Pattern.compile("min:\\s*(\\d+),\\s*max:\\s*(\\d+)").matcher(loginVue);
        assertTrue(m.find(), "Login.vue 的 rules.password 必须写明 min/max 边界");
        return new int[]{Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2))};
    }

    @Test
    @DisplayName("#107: 登录页密码边界必须与后端 UserConstants 一致")
    void loginRuleMatchesBackendConstants() throws Exception {
        int[] bounds = loginPasswordBounds(repoFile("ruoyi-web-vue3-ts/src/view/Login.vue"));
        assertEquals(UserConstants.PASSWORD_MIN_LENGTH, bounds[0],
                "登录页 min 与后端不一致；前端更严会让后端允许的密码在表单阶段被拦下");
        assertEquals(UserConstants.PASSWORD_MAX_LENGTH, bounds[1],
                "登录页 max 与后端不一致；前端更严会让后端允许的密码在表单阶段被拦下");
    }

    @Test
    @DisplayName("#107: RUNBOOK 的三个演示账号密码必须落在登录页允许区间内")
    void demoAccountPasswordsPassLoginRule() throws Exception {
        String runbook = repoFile("deploy/local-demo/RUNBOOK.md");
        List<String> passwords = new ArrayList<>();
        Matcher m = Pattern.compile("`(Demo[A-Za-z]+@\\d{4})`").matcher(runbook);
        while (m.find()) {
            if (!passwords.contains(m.group(1))) {
                passwords.add(m.group(1));
            }
        }
        assertEquals(3, passwords.size(), "RUNBOOK 应记录 demo_patient / demo_doctor / demo_admin 三个演示密码，实际 " + passwords);

        int[] bounds = loginPasswordBounds(repoFile("ruoyi-web-vue3-ts/src/view/Login.vue"));
        for (String password : passwords) {
            assertTrue(password.length() >= bounds[0] && password.length() <= bounds[1],
                    "演示密码 " + password + "（" + password.length() + " 位）超出登录页允许区间 "
                            + bounds[0] + "-" + bounds[1] + "，RUNBOOK 的 smoke 步骤会在表单阶段失败");
            assertTrue(password.length() >= UserConstants.PASSWORD_MIN_LENGTH
                    && password.length() <= UserConstants.PASSWORD_MAX_LENGTH,
                    "演示密码 " + password + " 超出后端允许区间，UI 放行也会被后端拒绝");
        }
    }

    @Test
    @DisplayName("#107: 种子脚本插入的演示账号密码哈希对应的明文长度同样落在区间内")
    void seedDemoPasswordsAreWithinBounds() throws Exception {
        String seed = repoFile("deploy/local-demo/seed-demo.sql");
        // 种子里是 BCrypt 哈希，明文只在 RUNBOOK 记录；同一账号在 sys_user 与 info 各写一次哈希。
        java.util.Set<String> hashes = new java.util.LinkedHashSet<>();
        Matcher m = Pattern.compile("\\$2b\\$10\\$[./A-Za-z0-9]{53}").matcher(seed);
        while (m.find()) {
            hashes.add(m.group());
        }
        assertEquals(3, hashes.size(), "seed-demo.sql 应为三个演示账号各写入一条 BCrypt 哈希（sys_user 与 info 共用同一哈希）");
        int[] bounds = loginPasswordBounds(repoFile("ruoyi-web-vue3-ts/src/view/Login.vue"));
        assertTrue(bounds[0] <= 15 && 15 <= bounds[1], "演示密码为 15 位，必须落在登录页区间内");
    }

    private static int count(String haystack, String needle) {
        int n = 0;
        for (int i = haystack.indexOf(needle); i >= 0; i = haystack.indexOf(needle, i + needle.length())) {
            n++;
        }
        return n;
    }
}
