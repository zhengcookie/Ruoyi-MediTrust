package com.ruoyi.system.guideline;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ruoyi.common.core.domain.entity.SysRole;
import com.ruoyi.common.core.domain.entity.SysUser;
import com.ruoyi.common.core.domain.model.LoginUser;
import com.ruoyi.system.config.MediTrustStartupSelfCheck;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.BeanCreationException;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.MapPropertySource;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * #145 isolation baseline checks. Only fictional strings and unreachable 127.0.0.1:1
 * placeholders are used; no real database, Redis, blockchain node, or cert file is touched.
 */
class GuidelineIsolationBaselineTest {

    private static final String SENTINEL_DB_PASSWORD = "SentinelDbPass_145_DoNotLeak";

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    private AnnotationConfigApplicationContext contextWith(Map<String, Object> properties) {
        AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext();
        context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("isolatedTest145", properties));
        return context;
    }

    private static Map<String, Object> selfCheckProperties(boolean complete) {
        Map<String, Object> props = new HashMap<String, Object>();
        props.put("meditrust.startup.fail-fast", "true");
        props.put("meditrust.demo.local-enabled", "true");
        props.put("spring.datasource.druid.master.password", SENTINEL_DB_PASSWORD);
        if (complete) {
            props.put("spring.datasource.druid.master.url",
                    "jdbc:mysql://127.0.0.1:1/isolation_145_unreachable?connectTimeout=1000&socketTimeout=1000");
            props.put("spring.datasource.druid.master.username", "isolated_fictional_user");
            props.put("fisco.nodeList", "127.0.0.1:1");
            props.put("fisco.certPath", "target/nonexistent-isolated-cert-dir-145");
            props.put("fisco.contractAddress.evidence", "0x0000000000000000000000000000000000000000");
            props.put("meditrust.evidence.sign-master-key", "0123456789abcdef0123456789abcdef");
            props.put("meditrust.record.key", "0123456789abcdef0123456789abcdef");
        }
        return props;
    }

    @Test
    @DisplayName("启动自检经 Spring @Value 属性绑定：缺必需项 fail-closed 且异常信息不含密码")
    void startupSelfCheckBindsPropertiesAndFailsClosedWithoutLeakingPassword() {
        AnnotationConfigApplicationContext context = contextWith(selfCheckProperties(false));
        try {
            context.register(MediTrustStartupSelfCheck.class);
            BeanCreationException error = assertThrows(BeanCreationException.class, context::refresh);
            String allMessages = allMessages(error);
            assertTrue(allMessages.contains("MediTrust 启动自检失败"), allMessages);
            assertTrue(allMessages.contains("spring.datasource.druid.master.url"), allMessages);
            assertTrue(allMessages.contains("fisco.nodeList"), allMessages);
            assertFalse(allMessages.contains(SENTINEL_DB_PASSWORD),
                    "self-check failure must not leak the configured password value");
        } finally {
            context.close();
        }
    }

    @Test
    @DisplayName("自检只查配置存在性：不可达 127.0.0.1:1 占位 DB/FISCO 下通过且不创建 DataSource")
    void startupSelfCheckPassesWithUnreachablePlaceholderEndpointsWithoutConnecting() {
        AnnotationConfigApplicationContext context = contextWith(selfCheckProperties(true));
        try {
            context.register(MediTrustStartupSelfCheck.class);
            context.refresh();
            assertNotNull(context.getBean(MediTrustStartupSelfCheck.class));
            assertEquals(0, context.getBeansOfType(DataSource.class).size());
        } finally {
            context.close();
        }
    }

    @Configuration
    static class IsolatedGuidelineConfig {
        @Bean
        GuidelineService guidelineService() {
            return new GuidelineService();
        }

        @Bean
        GuidelineSecurity guidelineSecurity() {
            // Test-double role source from in-memory LoginUser roles; NOT production DB verification.
            return new GuidelineSecurity((login, key) ->
                    GuidelineSecurity.hasEnabledRole(login.getUser().getRoles(), key));
        }
    }

    @Test
    @DisplayName("不可达占位 DB/Redis/链端口下指南内存原型可用、缺模型返回 MODEL_UNAVAILABLE、无 DataSource")
    void guidelinePrototypeRunsInMemoryWithUnreachablePlaceholdersAndNoDatabase() {
        Map<String, Object> props = new HashMap<String, Object>(selfCheckProperties(true));
        props.put("meditrust.demo.local-enabled", "false");
        props.put("spring.redis.host", "127.0.0.1");
        props.put("spring.redis.port", "1");
        props.put("FACTORY_API_KEY", "");
        props.put("FACTORY_PRESET_API_KEY", "");
        AnnotationConfigApplicationContext context = contextWith(props);
        try {
            context.register(IsolatedGuidelineConfig.class);
            context.refresh();
            assertEquals(0, context.getBeansOfType(DataSource.class).size());

            GuidelineSecurity security = context.getBean(GuidelineSecurity.class);
            GuidelineService service = context.getBean(GuidelineService.class);

            SecurityContextHolder.getContext().setAuthentication(new AnonymousAuthenticationToken(
                    "test", "anonymousUser", Collections.singletonList(new SimpleGrantedAuthority("ROLE_ANONYMOUS"))));
            assertFalse(security.hasRole("doctor"));
            assertFalse(security.hasRole("admin"));

            authenticateWithRole("patient");
            assertFalse(security.hasRole("doctor"));
            authenticateWithRole("doctor");
            assertTrue(security.hasRole("doctor"));
            assertFalse(security.hasRole("admin"));

            GuidelineService.Document doc = service.add(
                    "Fictional Isolation Baseline", "Fictional Source", "v1",
                    "Blue flower is made of paper.");
            GuidelineService.Answer unconfigured = service.ask("blue flower", false);
            assertEquals(GuidelineService.Status.MODEL_UNAVAILABLE, unconfigured.status);
            assertFalse(unconfigured.demo);
            assertEquals(0, unconfigured.citations.size());

            GuidelineService.Answer demoAnswer = service.ask("blue flower", true);
            assertEquals(GuidelineService.Status.SUCCESS, demoAnswer.status);
            assertTrue(demoAnswer.demo);
            assertEquals(1, demoAnswer.citations.size());
            assertEquals("Blue flower is made of paper.", demoAnswer.citations.get(0).exactText);
            assertEquals("paragraph-1", demoAnswer.citations.get(0).fragmentId);

            assertTrue(service.disable(doc.id));
            assertEquals(GuidelineService.Status.NO_EVIDENCE, service.ask("blue flower", true).status);

            // Volatile state only: a fresh instance has no persisted documents to load.
            GuidelineService freshProcessView = new GuidelineService();
            try {
                assertTrue(freshProcessView.list().isEmpty());
            } finally {
                freshProcessView.shutdownPresetExecutor();
            }
        } finally {
            context.close();
        }
    }

    @Test
    @DisplayName("角色核验来源异常（如模拟不可达 DB 查询失败）时 GuidelineSecurity fail-closed")
    void roleVerifierFailureDeniesAccessInsteadOfThrowingDatabaseError() {
        GuidelineSecurity failingDbSecurity = new GuidelineSecurity((login, key) -> {
            throw new IllegalStateException("simulated unreachable jdbc:mysql://127.0.0.1:1");
        });
        authenticateWithRole("doctor");
        assertFalse(failingDbSecurity.hasRole("doctor"));
        assertFalse(failingDbSecurity.hasRole("admin"));
    }

    private static void authenticateWithRole(String roleKey) {
        SysRole role = new SysRole();
        role.setRoleKey(roleKey);
        role.setStatus("0");
        SysUser user = new SysUser();
        user.setRoles(Collections.singletonList(role));
        LoginUser login = new LoginUser(user, Collections.emptySet());
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(login, null, Collections.emptyList()));
    }

    private static String allMessages(Throwable error) {
        StringBuilder sb = new StringBuilder();
        List<Throwable> seen = new ArrayList<Throwable>();
        Throwable current = error;
        while (current != null && !seen.contains(current)) {
            seen.add(current);
            if (current.getMessage() != null) {
                sb.append(current.getMessage()).append('\n');
            }
            current = current.getCause();
        }
        return sb.toString();
    }
}