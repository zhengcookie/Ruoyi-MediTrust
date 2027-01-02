package com.ruoyi.test;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.ruoyi.common.core.domain.entity.SysRole;
import com.ruoyi.common.core.domain.entity.SysUser;
import com.ruoyi.common.core.domain.model.LoginUser;
import com.ruoyi.framework.security.handle.AuthenticationEntryPointImpl;
import com.ruoyi.system.guideline.FactoryPresetModelClient;
import com.ruoyi.system.guideline.GuidelinePresetAuditFilter;
import com.ruoyi.system.guideline.GuidelineSecurity;
import com.ruoyi.system.guideline.GuidelineService;
import com.ruoyi.system.guideline.PresetModelClient;
import com.ruoyi.web.controller.system.GuidelineController;
import java.nio.charset.StandardCharsets;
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
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockServletContext;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableGlobalMethodSecurity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

class GuidelinePresetAuditFilterTest {
    private static final String AUDIT_LOGGER = "guideline.preset.audit";
    private static final String VALID_CASE = "{\"caseId\":\"blue-starflower-basic\"}";
    private static final String SERVER_TOKEN = "server-secret-token-123";

    @Configuration @EnableWebMvc @EnableGlobalMethodSecurity(prePostEnabled = true)
    static class TestContext {
        static PresetModelClient presetClient;
        @Bean GuidelineService guidelineService() { return new GuidelineService(); }
        @Bean GuidelineSecurity guidelineSecurity() { return new GuidelineSecurity((login, key) -> GuidelineSecurity.hasEnabledRole(login.getUser().getRoles(), key)); }
        @Bean GuidelinePresetAuditFilter auditFilter() { return new GuidelinePresetAuditFilter(); }
        @Bean PresetModelClient delegatingPresetClient() {
            return preset -> presetClient.generate(preset);
        }
        @Bean GuidelineController guidelineController(GuidelineService service, PresetModelClient delegatingPresetClient) {
            return new GuidelineController(service, delegatingPresetClient);
        }
        @Bean Denied denied() { return new Denied(); }
    }
    @RestControllerAdvice static class Denied {
        @ExceptionHandler(AccessDeniedException.class)
        @ResponseStatus(org.springframework.http.HttpStatus.FORBIDDEN)
        void forbidden() { }
    }

    @Configuration @EnableWebMvc @EnableGlobalMethodSecurity(prePostEnabled = true)
    @Import(com.ruoyi.framework.web.exception.GlobalExceptionHandler.class)
    static class RealHandlerContext {
        static PresetModelClient presetClient;
        static boolean failService;
        @Bean GuidelineService guidelineService() {
            if (!failService) return new GuidelineService();
            return new GuidelineService() {
                @Override public Answer askPreset(String caseId, PresetModelClient client) {
                    throw new RuntimeException("patient-secret token=" + SERVER_TOKEN);
                }
            };
        }
        @Bean GuidelineSecurity guidelineSecurity() { return new GuidelineSecurity((login, key) -> GuidelineSecurity.hasEnabledRole(login.getUser().getRoles(), key)); }
        @Bean GuidelinePresetAuditFilter auditFilter() { return new GuidelinePresetAuditFilter(); }
        @Bean PresetModelClient presetClient() {
            return preset -> {
                if (presetClient == null) throw new AssertionError("denied request must not call model");
                return presetClient.generate(preset);
            };
        }
        @Bean GuidelineController guidelineController(GuidelineService service, PresetModelClient presetClient) {
            return new GuidelineController(service, presetClient);
        }
    }

    private AnnotationConfigWebApplicationContext context;
    private MockMvc mvc;
    private Logger auditLogger;
    private Level previousLevel;
    private ListAppender<ILoggingEvent> auditAppender;
    private final AtomicInteger modelCalls = new AtomicInteger();

    @BeforeEach void setup() {
        modelCalls.set(0);
        TestContext.presetClient = preset -> {
            modelCalls.incrementAndGet();
            return new GuidelineService.Answer(GuidelineService.Status.SUCCESS,
                    "虚构回答：蓝星花是蓝色花朵。",
                    Collections.singletonList(new GuidelineService.Citation(
                            "preset-blue-starflower-v1", "虚构蓝星花", "v1", "paragraph-1", "蓝色花朵")),
                    false);
        };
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
    }

    @AfterEach void cleanup() {
        if (auditLogger != null && auditAppender != null) {
            auditLogger.detachAppender(auditAppender);
            auditLogger.setLevel(previousLevel);
        }
        SecurityContextHolder.clearContext();
        if (context != null) context.close();
    }

    private MockHttpServletResponse call(String body) throws Exception {
        org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder req =
                post("/medical/guidelines/qa/preset");
        if (body != null) req.contentType("application/json").content(body.getBytes(StandardCharsets.UTF_8));
        return mvc.perform(req).andReturn().getResponse();
    }

    private MockHttpServletResponse callAt(String path, String body) throws Exception {
        return mvc.perform(post(path).contentType("application/json")
                .content(body.getBytes(StandardCharsets.UTF_8))).andReturn().getResponse();
    }

    private void role(String key) {
        SysRole role = new SysRole(); role.setRoleKey(key); role.setStatus("0");
        SysUser user = new SysUser(); user.setRoles(Collections.singletonList(role));
        LoginUser login = new LoginUser(user, Collections.emptySet());
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(login, null, Collections.emptyList()));
    }

    private ILoggingEvent singleAuditEvent() {
        List<ILoggingEvent> events = auditAppender.list;
        assertEquals(1, events.size(), "expected exactly one audit log line");
        return events.get(0);
    }

    private static void assertSafeAuditLine(ILoggingEvent event, String expectedStatus) {
        String message = event.getFormattedMessage();
        assertTrue(message.matches("requestId=[0-9a-f]{32} status=" + expectedStatus + " durationMs=\\d+"),
                "unexpected audit line: " + message);
        assertNull(event.getThrowableProxy(), "audit must not attach exception messages");
        for (String forbidden : new String[]{"blue-starflower", "蓝星花", "蓝色花朵", "医学免责声明", "paragraph-1",
                "preset-blue-starflower-v1", SERVER_TOKEN, "患者隐私秘密", "caseId", "question"}) {
            assertFalse(message.contains(forbidden), "audit leaked: " + forbidden + " in " + message);
        }
    }

    @Test void doctorSuccessLogsOnlyRequestIdBusinessStatusAndLatency() throws Exception {
        role("doctor");
        MockHttpServletResponse response = call(VALID_CASE);
        assertEquals(200, response.getStatus());
        assertTrue(response.getContentAsString().contains("SUCCESS"));
        String requestId = response.getHeader("X-Request-Id");
        assertNotNull(requestId);
        assertTrue(requestId.matches("[0-9a-f]{32}"));
        assertSafeAuditLine(singleAuditEvent(), "SUCCESS");
        assertTrue(singleAuditEvent().getFormattedMessage().contains("requestId=" + requestId + " "));
    }

    @Test void disabledOutboundIsAuditedAsBusinessStatusWithoutSecretOrBody() throws Exception {
        role("doctor");
        AtomicInteger delegations = new AtomicInteger();
        FactoryPresetModelClient disabledClient = new FactoryPresetModelClient(false, SERVER_TOKEN,
                "http://127.0.0.1:18080/v1/chat/completions");
        TestContext.presetClient = preset -> {
            delegations.incrementAndGet();
            return disabledClient.generate(preset);
        };
        MockHttpServletResponse response = call(VALID_CASE);
        assertEquals(200, response.getStatus());
        assertTrue(response.getContentAsString().contains("OUTBOUND_DISABLED"));
        assertSafeAuditLine(singleAuditEvent(), "OUTBOUND_DISABLED");
        assertEquals(1, delegations.get(), "controller must delegate exactly once to the disabled client");
        assertEquals(0, modelCalls.get(), "the old success double must not be called");
    }

    @Test void equivalentMvcPathsAreAuditedAndCannotBypassTheFilter() throws Exception {
        role("doctor");
        String[] equivalentPaths = {
            "/medical/guidelines/qa/preset/",
            "/medical/guidelines/qa/preset;x=1"
        };
        for (String path : equivalentPaths) {
            auditAppender.list.clear();
            int before = modelCalls.get();
            MockHttpServletResponse response = callAt(path, VALID_CASE);
            assertEquals(200, response.getStatus(), path);
            assertTrue(response.getContentAsString().contains("SUCCESS"), path);
            assertNotNull(response.getHeader("X-Request-Id"), path);
            assertSafeAuditLine(singleAuditEvent(), "SUCCESS");
            assertEquals(before + 1, modelCalls.get(), path);
        }
        // Encoded semicolons are decoded once by Spring MVC; raw servlet requests must normalize them too.
        assertTrue(GuidelinePresetAuditFilter.isPresetRequest(
                new MockHttpServletRequest("POST", "/medical/guidelines/qa/preset%3Bx=1")));
        assertTrue(GuidelinePresetAuditFilter.isPresetRequest(
                new MockHttpServletRequest("POST", "/medical/guidelines/qa/preset;x=1")));
        assertTrue(GuidelinePresetAuditFilter.isPresetRequest(
                new MockHttpServletRequest("POST", "/medical/guidelines/qa/preset/")));
    }

    @Test void deniedPatientAndMalformedBodyAreAuditedAsClientErrorWithoutContent() throws Exception {
        role("patient");
        MockHttpServletResponse denied = call(VALID_CASE);
        assertEquals(403, denied.getStatus());
        assertNotNull(denied.getHeader("X-Request-Id"));
        assertSafeAuditLine(singleAuditEvent(), "CLIENT_ERROR");
        assertEquals(0, modelCalls.get());

        auditAppender.list.clear();
        role("doctor");
        MockHttpServletResponse bad = call("{\"caseId\":\"blue-starflower-basic\",\"question\":\"患者隐私秘密\"}");
        assertEquals(400, bad.getStatus());
        assertNotNull(bad.getHeader("X-Request-Id"));
        assertSafeAuditLine(singleAuditEvent(), "CLIENT_ERROR");
        assertEquals(0, modelCalls.get());
        assertFalse(bad.getContentAsString().contains("患者隐私秘密"));
    }

    @Test void disablingAssignedDoctorRoleRevokesNextCallInSameContextWithoutModelCall() throws Exception {
        // Models the current-principal role status check only; it is not real database or token revocation.
        SysRole doctor = new SysRole(); doctor.setRoleKey("doctor"); doctor.setStatus("0");
        SysUser user = new SysUser(); user.setRoles(Collections.singletonList(doctor));
        LoginUser login = new LoginUser(user, Collections.emptySet());
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(login, null, Collections.emptyList()));

        MockHttpServletResponse first = call(VALID_CASE);
        assertEquals(200, first.getStatus());
        assertEquals(1, modelCalls.get());
        assertSafeAuditLine(singleAuditEvent(), "SUCCESS");

        doctor.setStatus("1");
        auditAppender.list.clear();
        MockHttpServletResponse second = call(VALID_CASE);
        assertEquals(403, second.getStatus());
        assertEquals(1, modelCalls.get(), "revoked principal must not reach model client");
        assertSafeAuditLine(singleAuditEvent(), "CLIENT_ERROR");
    }

    @Test void realGlobalExceptionHandlerDenialAuditsClientErrorEvenWhenResponseIsHttp200() throws Exception {
        Logger handlerLogger = (Logger) LoggerFactory.getLogger(com.ruoyi.framework.web.exception.GlobalExceptionHandler.class);
        Level handlerPrevious = handlerLogger.getLevel();
        handlerLogger.setLevel(Level.ERROR);
        ListAppender<ILoggingEvent> handlerEvents = new ListAppender<>();
        handlerEvents.start();
        handlerLogger.addAppender(handlerEvents);
        AnnotationConfigWebApplicationContext realCtx = new AnnotationConfigWebApplicationContext();
        realCtx.setServletContext(new MockServletContext());
        realCtx.register(RealHandlerContext.class);
        realCtx.refresh();
        try {
            MockMvc realMvc = MockMvcBuilders.webAppContextSetup(realCtx)
                    .addFilters(realCtx.getBean(GuidelinePresetAuditFilter.class))
                    .build();
            role("patient");
            MockHttpServletResponse response = realMvc.perform(post("/medical/guidelines/qa/preset")
                    .contentType("application/json").content(VALID_CASE.getBytes(StandardCharsets.UTF_8)))
                    .andReturn().getResponse();
            assertEquals(200, response.getStatus(), "RuoYi handler keeps HTTP 200 with body code 403");
            assertEquals(403, com.fasterxml.jackson.databind.json.JsonMapper.builder().build()
                    .readTree(response.getContentAsByteArray()).path("code").asInt());
            assertNotNull(response.getHeader("X-Request-Id"));
            assertSafeAuditLine(singleAuditEvent(), "CLIENT_ERROR");
            assertTrue(handlerEvents.list.isEmpty(),
                    "preset endpoint must not also emit body-bearing generic exception logs");
        } finally {
            handlerLogger.detachAppender(handlerEvents);
            handlerLogger.setLevel(handlerPrevious);
            realCtx.close();
        }
    }

    @Test void realGlobalExceptionHandlerPresetRuntimeErrorReturnsGenericBodyAndAuditsServerError() throws Exception {
        Logger handlerLogger = (Logger) LoggerFactory.getLogger(com.ruoyi.framework.web.exception.GlobalExceptionHandler.class);
        Level handlerPrevious = handlerLogger.getLevel();
        handlerLogger.setLevel(Level.ERROR);
        ListAppender<ILoggingEvent> handlerEvents = new ListAppender<>();
        handlerEvents.start();
        handlerLogger.addAppender(handlerEvents);
        AnnotationConfigWebApplicationContext realCtx = new AnnotationConfigWebApplicationContext();
        realCtx.setServletContext(new MockServletContext());
        realCtx.register(RealHandlerContext.class);
        RealHandlerContext.failService = true;
        realCtx.refresh();
        try {
            MockMvc realMvc = MockMvcBuilders.webAppContextSetup(realCtx)
                    .addFilters(realCtx.getBean(GuidelinePresetAuditFilter.class))
                    .build();
            role("doctor");
            MockHttpServletResponse response = realMvc.perform(post("/medical/guidelines/qa/preset")
                    .contentType("application/json").content(VALID_CASE.getBytes(StandardCharsets.UTF_8)))
                    .andReturn().getResponse();
            assertEquals(200, response.getStatus());
            com.fasterxml.jackson.databind.JsonNode body = com.fasterxml.jackson.databind.json.JsonMapper.builder().build()
                    .readTree(response.getContentAsByteArray());
            assertEquals(500, body.path("code").asInt());
            assertFalse(response.getContentAsString().contains(SERVER_TOKEN), "error response must not echo exception message");
            assertFalse(response.getContentAsString().contains("patient-secret"));
            assertNotNull(response.getHeader("X-Request-Id"));
            assertSafeAuditLine(singleAuditEvent(), "SERVER_ERROR");
            assertTrue(handlerEvents.list.isEmpty(),
                    "preset runtime error must not emit URI/exception-bearing generic logs");
        } finally {
            RealHandlerContext.failService = false;
            RealHandlerContext.presetClient = null;
            handlerLogger.detachAppender(handlerEvents);
            handlerLogger.setLevel(handlerPrevious);
            realCtx.close();
        }
    }

    @Test void unauthenticatedEntryPointIsAuditedAsClientErrorEvenWhenResponseIsHttp200() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/medical/guidelines/qa/preset");
        request.setContent(VALID_CASE.getBytes(StandardCharsets.UTF_8));
        MockHttpServletResponse response = new MockHttpServletResponse();
        GuidelinePresetAuditFilter filter = new GuidelinePresetAuditFilter();
        filter.doFilter(request, response, (servletRequest, servletResponse) ->
                new AuthenticationEntryPointImpl().commence((javax.servlet.http.HttpServletRequest) servletRequest,
                        (javax.servlet.http.HttpServletResponse) servletResponse,
                        new InsufficientAuthenticationException("token=" + SERVER_TOKEN)));

        assertEquals(200, response.getStatus());
        assertTrue(response.getContentAsString().contains("401"));
        assertSafeAuditLine(singleAuditEvent(), "CLIENT_ERROR");
        assertEquals(0, modelCalls.get());
    }
}
