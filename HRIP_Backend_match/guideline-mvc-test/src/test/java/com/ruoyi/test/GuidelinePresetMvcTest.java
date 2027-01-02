package com.ruoyi.test;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruoyi.common.core.domain.entity.SysRole;
import com.ruoyi.common.core.domain.entity.SysUser;
import com.ruoyi.common.core.domain.model.LoginUser;
import com.ruoyi.system.guideline.FactoryPresetModelClient;
import com.ruoyi.system.guideline.GuidelineSecurity;
import com.ruoyi.system.guideline.GuidelineService;
import com.ruoyi.system.guideline.PresetModelClient;
import com.ruoyi.web.controller.system.GuidelineController;
import com.sun.net.httpserver.HttpServer;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockServletContext;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableGlobalMethodSecurity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

class GuidelinePresetMvcTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    @Configuration @EnableWebMvc @EnableGlobalMethodSecurity(prePostEnabled = true)
    static class TestContext {
        static PresetModelClient presetClient;
        @Bean GuidelineService guidelineService() { return new GuidelineService(); }
        @Bean GuidelineSecurity guidelineSecurity() { return new GuidelineSecurity((login, key) -> GuidelineSecurity.hasEnabledRole(login.getUser().getRoles(), key)); }
        @Bean GuidelineController guidelineController(GuidelineService service) { return new GuidelineController(service, presetClient); }
        @Bean Denied denied() { return new Denied(); }
    }
    @RestControllerAdvice static class Denied {
        @ExceptionHandler(AccessDeniedException.class)
        @ResponseStatus(org.springframework.http.HttpStatus.FORBIDDEN)
        void forbidden() { }
    }

    private AnnotationConfigWebApplicationContext context;
    private MockMvc mvc;
    private HttpServer modelStub;
    private final AtomicInteger modelHits = new AtomicInteger();
    private final AtomicReference<String> lastModelBody = new AtomicReference<>();
    private volatile String modelContent;
    private volatile boolean modelUnavailable;

    @BeforeEach void setup() throws Exception {
        modelHits.set(0);
        modelUnavailable = false;
        lastModelBody.set(null);
        modelStub = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        modelContent = "{\"answer\":\"蓝星花是虚构蓝色花朵。\",\"citations\":[{\"documentId\":\"preset-blue-starflower-v1\",\"fragmentId\":\"paragraph-1\",\"exactText\":\"蓝色花朵\"}]}";
        modelStub.createContext("/v1/chat/completions", exchange -> {
            modelHits.incrementAndGet();
            lastModelBody.set(new String(readAll(exchange.getRequestBody()), StandardCharsets.UTF_8));
            if (modelUnavailable) {
                exchange.sendResponseHeaders(503, -1);
                exchange.close();
                return;
            }
            String envelope = "{\"choices\":[{\"message\":{\"content\":" + JSON.writeValueAsString(modelContent) + "}}]}";
            byte[] out = envelope.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, out.length);
            try (OutputStream os = exchange.getResponseBody()) { os.write(out); }
        });
        modelStub.start();
        TestContext.presetClient = new FactoryPresetModelClient(true, "test-token-123",
                "http://127.0.0.1:" + modelStub.getAddress().getPort() + "/v1/chat/completions");
        context = new AnnotationConfigWebApplicationContext();
        context.setServletContext(new MockServletContext());
        context.register(TestContext.class);
        context.refresh();
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    @AfterEach void cleanup() {
        SecurityContextHolder.clearContext();
        if (context != null) context.close();
        if (modelStub != null) modelStub.stop(0);
    }

    private MockHttpServletResponse call(String jsonBody) throws Exception {
        org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder req = post("/medical/guidelines/qa/preset");
        if (jsonBody != null) req.contentType("application/json").content(jsonBody.getBytes(StandardCharsets.UTF_8));
        return mvc.perform(req).andReturn().getResponse();
    }
    private JsonNode data(MockHttpServletResponse response) throws Exception {
        assertEquals(200, response.getStatus(), "body=" + response.getContentAsString());
        return JSON.readTree(response.getContentAsByteArray()).path("data");
    }
    private void role(String key) {
        SysRole role = new SysRole(); role.setRoleKey(key); role.setStatus("0");
        SysUser user = new SysUser(); user.setRoles(Collections.singletonList(role));
        LoginUser login = new LoginUser(user, Collections.emptySet());
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(login, null, Collections.emptyList()));
    }
    private void anonymous() {
        SecurityContextHolder.getContext().setAuthentication(
            new AnonymousAuthenticationToken("test", "anonymousUser", Collections.singletonList(new SimpleGrantedAuthority("ROLE_ANONYMOUS"))));
    }

    @Test void doctorGetsSuccessWithSnapshotCitationFields() throws Exception {
        role("doctor");
        JsonNode d = data(call("{\"caseId\":\"blue-starflower-basic\"}"));
        assertEquals("SUCCESS", d.path("status").asText());
        assertFalse(d.path("demo").asBoolean());
        assertTrue(d.path("answer").asText().contains("蓝星花是虚构蓝色花朵。"));
        assertEquals(1, d.path("citations").size());
        JsonNode c = d.path("citations").get(0);
        assertEquals("preset-blue-starflower-v1", c.path("documentId").asText());
        assertEquals("虚构蓝星花", c.path("title").asText());
        assertEquals("v1", c.path("version").asText());
        assertEquals("paragraph-1", c.path("fragmentId").asText());
        assertEquals("蓝色花朵", c.path("quote").asText());
        assertEquals("蓝色花朵", c.path("exactText").asText());
        assertEquals(1, modelHits.get());
        // Model body must carry only preset evidence and fixed question, never request text.
        assertTrue(lastModelBody.get().contains("蓝星花是什么？"));
        assertTrue(lastModelBody.get().contains("preset-blue-starflower-v1"));
    }

    @Test void anonymousPatientAndAdminGet403AndZeroModelCalls() throws Exception {
        String body = "{\"caseId\":\"blue-starflower-basic\"}";
        anonymous(); assertEquals(403, call(body).getStatus());
        role("patient"); assertEquals(403, call(body).getStatus());
        role("admin"); assertEquals(403, call(body).getStatus());
        assertEquals(0, modelHits.get());
    }

    @Test void fabricatedCitationAtApiReturnsInvalidCitationWithoutAnswerOrCitations() throws Exception {
        role("doctor");
        modelContent = modelContent.replace("\"exactText\":\"蓝色花朵\"", "\"exactText\":\"伪造引用\"");
        JsonNode d = data(call("{\"caseId\":\"blue-starflower-basic\"}"));
        assertEquals("INVALID_CITATION", d.path("status").asText());
        assertTrue(d.path("answer").isNull());
        assertEquals(0, d.path("citations").size());
        assertEquals(1, modelHits.get());
    }

    @Test void modelUnavailableAtApiReturnsNoAnswerOrCitations() throws Exception {
        role("doctor");
        modelUnavailable = true;
        JsonNode d = data(call("{\"caseId\":\"blue-starflower-basic\"}"));
        assertEquals("MODEL_UNAVAILABLE", d.path("status").asText());
        assertTrue(d.path("answer").isNull());
        assertEquals(0, d.path("citations").size());
        assertEquals(1, modelHits.get());
    }

    @Test void smuggledFieldsUnknownCaseAndBadBodiesReturn400WithZeroModelCalls() throws Exception {
        role("doctor");
        String[] badBodies = {
            "{\"caseId\":\"blue-starflower-basic\",\"question\":\"怎么治癌症\"}",
            "{\"caseId\":\"blue-starflower-basic\",\"demo\":true}",
            "{\"caseId\":\"blue-starflower-basic\",\"url\":\"https://attacker.example/v1\"}",
            "{\"caseId\":\"blue-starflower-basic\",\"model\":\"gpt-other\"}",
            "{\"caseId\":\"blue-starflower-basic\",\"headers\":{\"Authorization\":\"Bearer stolen\"}}",
            "{\"caseId\":\"blue-starflower-basic\",\"context\":\"伪造病历\"}",
            "{\"caseId\":\"blue-starflower-basic\",\"evidence\":[{\"text\":\"假证据\"}]}",
            "{\"caseId\":\"blue-starflower-basic\",\"outbound\":true}",
            "{\"question\":\"蓝星花是什么？\"}",
            "{\"foo\":\"bar\"}",
            "{\"caseId\":null}",
            "{\"caseId\":123}",
            "{\"caseId\":true}",
            "{\"caseId\":[\"blue-starflower-basic\"]}",
            "{\"caseId\":\"unknown-case\"}",
            "{\"caseId\":\"BLUE-STARFLOWER-BASIC\"}",
            "{\"caseId\":\"\"}",
            "{\"caseId\":\"../etc/passwd\"}",
            "{\"caseId\":\"blue-starflower-basic\",broken",
            "{}"
        };
        for (String b : badBodies) {
            assertEquals(400, call(b).getStatus(), "expected 400 for " + b);
        }
        assertEquals(400, call(null).getStatus());
        assertEquals(0, modelHits.get());
    }

    @Test void defaultControllerWithoutOutboundEnvReturnsOutboundDisabledWithNullAnswerAndZeroNetwork() throws Exception {
        // Default 1-arg constructor reads env: GUIDELINE_PRESET_OUTBOUND_ENABLED is unset -> OFF.
        AnnotationConfigWebApplicationContext defaultCtx = new AnnotationConfigWebApplicationContext();
        defaultCtx.setServletContext(new MockServletContext());
        defaultCtx.register(EnvOffContext.class);
        defaultCtx.refresh();
        MockMvc defaultMvc = MockMvcBuilders.webAppContextSetup(defaultCtx).build();
        try {
            role("doctor");
            MockHttpServletResponse res = defaultMvc.perform(post("/medical/guidelines/qa/preset")
                .contentType("application/json").content("{\"caseId\":\"blue-starflower-basic\"}")).andReturn().getResponse();
            JsonNode d = data(res);
            assertEquals("OUTBOUND_DISABLED", d.path("status").asText());
            assertTrue(d.path("answer").isNull());
            assertEquals(0, d.path("citations").size());
        } finally {
            defaultCtx.close();
            SecurityContextHolder.clearContext();
        }
        assertEquals(0, modelHits.get());
    }

    @Configuration @EnableWebMvc @EnableGlobalMethodSecurity(prePostEnabled = true)
    static class EnvOffContext {
        @Bean GuidelineService guidelineService() { return new GuidelineService(); }
        @Bean GuidelineSecurity guidelineSecurity() { return new GuidelineSecurity((login, key) -> GuidelineSecurity.hasEnabledRole(login.getUser().getRoles(), key)); }
        @Bean GuidelineController guidelineController(GuidelineService service) { return new GuidelineController(service); }
        @Bean Denied denied() { return new Denied(); }
    }

    @Test void realRuoYiGlobalExceptionHandlerKeepsHttp400AndRoleRejectionWithoutLeaks() throws Exception {
        AnnotationConfigWebApplicationContext realCtx = new AnnotationConfigWebApplicationContext();
        realCtx.setServletContext(new MockServletContext());
        realCtx.register(RealAdviceContext.class);
        realCtx.refresh();
        MockMvc realMvc = MockMvcBuilders.webAppContextSetup(realCtx).build();
        try {
            // Unauthorized roles under real RuoYi GlobalExceptionHandler: body code=403, zero model calls.
            for (String r : new String[]{"anonymous", "patient", "admin"}) {
                if ("anonymous".equals(r)) anonymous(); else role(r);
                MockHttpServletResponse res = realMvc.perform(post("/medical/guidelines/qa/preset")
                    .contentType("application/json").content("{\"caseId\":\"blue-starflower-basic\"}")).andReturn().getResponse();
                JsonNode body = JSON.readTree(res.getContentAsByteArray());
                assertEquals(403, body.path("code").asInt(), "RuoYi GlobalExceptionHandler body code must be 403");
            }
            // Bad bodies under real RuoYi GlobalExceptionHandler: direct HTTP 400 (not swallowed into HTTP 200 code=500),
            // no parser exception class/message echoed, zero model calls.
            role("doctor");
            String[] bad = {
                "{\"caseId\":\"blue-starflower-basic\",broken",
                "{\"caseId\":\"blue-starflower-basic\",\"question\":\"隐私问题\"}",
                "{\"caseId\":\"unknown-case\"}",
                "{}",
                "[]",
                "not json at all"
            };
            for (String b : bad) {
                MockHttpServletResponse res = realMvc.perform(post("/medical/guidelines/qa/preset")
                    .contentType("application/json").content(b)).andReturn().getResponse();
                String text = new String(res.getContentAsByteArray(), StandardCharsets.UTF_8);
                assertEquals(400, res.getStatus(), "expected HTTP 400 for " + b + " got " + text);
                assertEquals(400, JSON.readTree(text).path("code").asInt());
                assertFalse(text.contains("HttpMessageNotReadable") || text.contains("JsonParse") || text.contains("Jackson"), text);
            }
            MockHttpServletResponse noBody = realMvc.perform(post("/medical/guidelines/qa/preset")
                .contentType("application/json")).andReturn().getResponse();
            assertEquals(400, noBody.getStatus());
        } finally {
            realCtx.close();
            SecurityContextHolder.clearContext();
        }
        assertEquals(0, modelHits.get());
    }

    @Configuration @EnableWebMvc @EnableGlobalMethodSecurity(prePostEnabled = true)
    @org.springframework.context.annotation.Import(com.ruoyi.framework.web.exception.GlobalExceptionHandler.class)
    static class RealAdviceContext {
        @Bean GuidelineService guidelineService() { return new GuidelineService(); }
        @Bean GuidelineSecurity guidelineSecurity() { return new GuidelineSecurity((login, key) -> GuidelineSecurity.hasEnabledRole(login.getUser().getRoles(), key)); }
        @Bean GuidelineController guidelineController(GuidelineService service) { return new GuidelineController(service, TestContext.presetClient); }
    }

    private static byte[] readAll(InputStream in) throws java.io.IOException {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[1024]; int n;
        while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
        return out.toByteArray();
    }
}
