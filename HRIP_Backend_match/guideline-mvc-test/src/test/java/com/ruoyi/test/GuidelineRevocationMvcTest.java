package com.ruoyi.test;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruoyi.common.core.domain.entity.SysRole;
import com.ruoyi.common.core.domain.entity.SysUser;
import com.ruoyi.common.core.domain.model.LoginUser;
import com.ruoyi.framework.web.exception.GlobalExceptionHandler;
import com.ruoyi.system.guideline.FactoryPresetModelClient;
import com.ruoyi.system.guideline.GuidelinePresetAuditFilter;
import com.ruoyi.system.guideline.GuidelineSecurity;
import com.ruoyi.system.guideline.GuidelineService;
import com.ruoyi.system.guideline.PresetModelClient;
import com.ruoyi.web.controller.system.GuidelineController;
import com.sun.net.httpserver.HttpServer;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockServletContext;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableGlobalMethodSecurity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

/**
 * 撤权后的端到端服务内行为：缓存中的 LoginUser 始终保持医生角色不变，
 * 模拟数据库账号/角色状态变化后，验证旧令牌立即被拒、真实模型端点零新增调用、审计记 CLIENT_ERROR。
 */
class GuidelineRevocationMvcTest {
    private static final String AUDIT_LOGGER = "guideline.preset.audit";
    private static final String VALID_CASE = "{\"caseId\":\"blue-starflower-basic\"}";
    private static final String MODEL_SECRET = "model-server-secret-token-999";
    private static final ObjectMapper JSON = new ObjectMapper();

    /** 可变的数据库当前状态（测试期间 LoginUser 缓存副本完全不改动）。 */
    static class DbState {
        String status = "0";
        String delFlag = "0";
        List<SysRole> roles = new ArrayList<>(Collections.singletonList(role("doctor", "0")));
        void reset() {
            status = "0"; delFlag = "0";
            roles = new ArrayList<>(Collections.singletonList(role("doctor", "0")));
        }
    }

    @Configuration @EnableWebMvc @EnableGlobalMethodSecurity(prePostEnabled = true)
    @Import(GlobalExceptionHandler.class)
    static class TestContext {
        static DbState db;
        static PresetModelClient modelClient;
        @Bean GuidelineService guidelineService() { return new GuidelineService(); }
        @Bean GuidelineSecurity guidelineSecurity() {
            // 与生产 SQL 语义一致的实时核验：查当前账号状态/删除标记与当前有效角色，不看缓存 roles。
            return new GuidelineSecurity((login, key) -> {
                if (login.getUserId() == null) return false;
                if (!"0".equals(db.status) || !"0".equals(db.delFlag)) return false;
                return GuidelineSecurity.hasEnabledRole(db.roles, key);
            });
        }
        @Bean GuidelinePresetAuditFilter auditFilter() { return new GuidelinePresetAuditFilter(); }
        @Bean PresetModelClient presetClient() {
            return preset -> {
                if (modelClient == null) throw new AssertionError("denied request must not reach model client");
                return modelClient.generate(preset);
            };
        }
        @Bean GuidelineController guidelineController(GuidelineService service, PresetModelClient presetClient) {
            return new GuidelineController(service, presetClient);
        }
    }

    private AnnotationConfigWebApplicationContext context;
    private MockMvc mvc;
    private HttpServer modelStub;
    private final AtomicInteger modelHits = new AtomicInteger();
    private Logger auditLogger;
    private Level previousLevel;
    private ListAppender<ILoggingEvent> auditAppender;

    @BeforeEach void setup() throws Exception {
        modelHits.set(0);
        TestContext.db = new DbState();
        modelStub = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        String modelContent = "{\"answer\":\"蓝星花是虚构蓝色花朵。\",\"citations\":[{\"documentId\":\"preset-blue-starflower-v1\",\"fragmentId\":\"paragraph-1\",\"exactText\":\"蓝色花朵\"}]}";
        modelStub.createContext("/v1/chat/completions", exchange -> {
            modelHits.incrementAndGet();
            String envelope = "{\"choices\":[{\"message\":{\"content\":" + JSON.writeValueAsString(modelContent) + "}}]}";
            byte[] out = envelope.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, out.length);
            try (OutputStream os = exchange.getResponseBody()) { os.write(out); }
        });
        modelStub.start();
        TestContext.modelClient = new FactoryPresetModelClient(true, MODEL_SECRET,
                "http://127.0.0.1:" + modelStub.getAddress().getPort() + "/v1/chat/completions");
        context = new AnnotationConfigWebApplicationContext();
        context.setServletContext(new MockServletContext());
        context.register(TestContext.class);
        context.refresh();
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean(GuidelinePresetAuditFilter.class))
                .build();
        auditLogger = (Logger) LoggerFactory.getLogger(AUDIT_LOGGER);
        previousLevel = auditLogger.getLevel();
        auditLogger.setLevel(Level.INFO);
        auditAppender = new ListAppender<>();
        auditAppender.start();
        auditLogger.addAppender(auditAppender);

        // 登录时签发的旧令牌：后续撤权只改 DB，此缓存对象保持不变。
        SysUser cachedUser = new SysUser();
        cachedUser.setUserId(900002L);
        cachedUser.setStatus("0");
        cachedUser.setDelFlag("0");
        cachedUser.setRoles(new ArrayList<>(Collections.singletonList(role("doctor", "0"))));
        LoginUser login = new LoginUser(900002L, null, cachedUser, Collections.emptySet());
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(login, null, Collections.emptyList()));
    }

    @AfterEach void cleanup() {
        if (auditLogger != null && auditAppender != null) {
            auditLogger.detachAppender(auditAppender);
            auditLogger.setLevel(previousLevel);
        }
        SecurityContextHolder.clearContext();
        if (context != null) context.close();
        if (modelStub != null) modelStub.stop(0);
    }

    @Test void disablingAccountRejectsOldTokenWithZeroFurtherModelCalls() throws Exception {
        assertSuccess(1);
        TestContext.db.status = "1"; // 数据库停用账号
        assertDeniedOnce(1);
    }

    @Test void cancellingDoctorRoleAssignmentRejectsOldTokenWithZeroFurtherModelCalls() throws Exception {
        assertSuccess(1);
        TestContext.db.roles.clear(); // 取消 sys_user_role 分配
        assertDeniedOnce(1);
        assertDeniedOnce(1);
    }

    @Test void disablingDoctorRoleOrSoftDeletingAccountRejectsOldToken() throws Exception {
        assertSuccess(1);
        TestContext.db.roles.set(0, role("doctor", "1")); // 角色被停用
        assertDeniedOnce(1);
        TestContext.db.roles.set(0, role("doctor", "0"));
        TestContext.db.delFlag = "2"; // 账号被逻辑删除
        assertDeniedOnce(1);
    }

    @Test void reGrantingRoleRestoresOldTokenWhenDbShowsActiveAgain() throws Exception {
        assertSuccess(1);
        TestContext.db.roles.clear();
        assertDeniedOnce(1);
        TestContext.db.roles.add(role("doctor", "0"));
        assertSuccess(2); // 不做负缓存，数据库恢复后仍按当前权限判定
    }

    private void assertSuccess(int expectedModelHits) throws Exception {
        MvcResult result = mvc.perform(post("/medical/guidelines/qa/preset")
                .contentType("application/json").content(VALID_CASE.getBytes(StandardCharsets.UTF_8))).andReturn();
        String body = new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
        assertEquals(200, result.getResponse().getStatus(), body);
        JsonNode json = JSON.readTree(body);
        assertEquals(200, json.get("code").asInt(), body);
        assertEquals("SUCCESS", json.get("data").get("status").asText(), body);
        assertEquals(expectedModelHits, modelHits.get());
        assertAudit("SUCCESS", result.getResponse().getHeader("X-Request-Id"));
    }

    private void assertDeniedOnce(int expectedModelHits) throws Exception {
        int auditBefore = auditAppender.list.size();
        MvcResult result = mvc.perform(post("/medical/guidelines/qa/preset")
                .contentType("application/json").content(VALID_CASE.getBytes(StandardCharsets.UTF_8))).andReturn();
        String body = new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
        JsonNode json = JSON.readTree(body);
        assertEquals(403, json.get("code").asInt(), "expected body code 403, got: " + body);
        assertEquals(expectedModelHits, modelHits.get(), "revoked token must trigger zero new model calls");
        assertEquals(auditBefore + 1, auditAppender.list.size(), "denied call must emit exactly one audit line");
        assertAudit("CLIENT_ERROR", result.getResponse().getHeader("X-Request-Id"));
    }

    private void assertAudit(String status, String responseRequestId) {
        assertNotNull(responseRequestId);
        List<ILoggingEvent> lines = auditAppender.list;
        ILoggingEvent last = lines.get(lines.size() - 1);
        String msg = last.getFormattedMessage();
        assertTrue(msg.matches("requestId=[0-9a-f]{32} status=" + status + " durationMs=\\d+"), msg);
        assertTrue(msg.contains("requestId=" + responseRequestId), msg);
        for (ILoggingEvent line : lines) {
            String m = line.getFormattedMessage();
            assertFalse(m.contains("blue-starflower"), m);
            assertFalse(m.contains(MODEL_SECRET), m);
            assertFalse(m.contains("Authorization"), m);
        }
    }

    private static SysRole role(String key, String status) {
        SysRole r = new SysRole(); r.setRoleKey(key); r.setStatus(status); return r;
    }
}
