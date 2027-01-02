package com.ruoyi.test;

import static org.junit.jupiter.api.Assertions.*;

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
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterEach;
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
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

/**
 * Real socket HTTP end-to-end test over two loopback HTTP servers:
 * client --(real TCP)--> API bridge --(Spring MVC)--> controller/service --(real TCP)--> model stub.
 * Roles are supplied via X-Test-Role for test harness only: NOT production authentication.
 * No database, Redis, blockchain, or external network is touched.
 */
class GuidelinePresetHttpE2ETest {
    private static final ObjectMapper JSON = new ObjectMapper();

    @Configuration
    @EnableWebMvc
    @EnableGlobalMethodSecurity(prePostEnabled = true)
    static class ContextConfig {
        static volatile PresetModelClient client;
        @Bean GuidelineService guidelineService() { return new GuidelineService(); }
        @Bean GuidelineSecurity guidelineSecurity() { return new GuidelineSecurity((login, key) -> GuidelineSecurity.hasEnabledRole(login.getUser().getRoles(), key)); }
        @Bean GuidelineController guidelineController(GuidelineService s) {
            return new GuidelineController(s, client);
        }
        @Bean Denied denied() { return new Denied(); }
    }
    @RestControllerAdvice static class Denied {
        @ExceptionHandler(AccessDeniedException.class)
        @ResponseStatus(org.springframework.http.HttpStatus.FORBIDDEN)
        void forbidden() { }
    }

    private static final class Fixture {
        final HttpServer modelStub;
        HttpServer apiBridge;
        String baseUrl;
        final String modelUrl;
        final int[] modelHits = {0};
        final String[] lastModelBody = new String[1];
        AnnotationConfigWebApplicationContext webCtx;
        volatile MockMvc mvc;

        Fixture(boolean outboundEnabled) throws Exception {
            String content = "{\"answer\":\"蓝星花是虚构蓝色花朵。\",\"citations\":[{\"documentId\":\"preset-blue-starflower-v1\",\"fragmentId\":\"paragraph-1\",\"exactText\":\"蓝色花朵\"}]}";
            String envelope = "{\"choices\":[{\"message\":{\"content\":" + JSON.writeValueAsString(content) + "}}]}";
            modelStub = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            modelStub.setExecutor(Executors.newCachedThreadPool());
            modelStub.createContext("/v1/chat/completions", exchange -> {
                synchronized (modelHits) {
                    modelHits[0]++;
                    lastModelBody[0] = new String(readAll(exchange.getRequestBody()), StandardCharsets.UTF_8);
                }
                byte[] out = envelope.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, out.length);
                try (OutputStream os = exchange.getResponseBody()) { os.write(out); }
            });
            modelStub.start();
            modelUrl = "http://127.0.0.1:" + modelStub.getAddress().getPort() + "/v1/chat/completions";

            rebuildContext(new FactoryPresetModelClient(outboundEnabled, "loopback-token", modelUrl));

            apiBridge = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            apiBridge.setExecutor(Executors.newCachedThreadPool());
            apiBridge.createContext("/", exchange -> {
                int status = 500;
                byte[] bodyOut = new byte[0];
                try {
                    setTestIdentity(exchange.getRequestHeaders().getFirst("X-Test-Role"));
                    if (!"POST".equals(exchange.getRequestMethod()) || !"/medical/guidelines/qa/preset".equals(exchange.getRequestURI().getPath())) {
                        status = 404;
                    } else {
                        byte[] bodyBytes = readAll(exchange.getRequestBody());
                        MockHttpServletResponse res = mvc.perform(MockMvcRequestBuilders
                            .post("/medical/guidelines/qa/preset").contentType("application/json; charset=UTF-8").content(bodyBytes))
                            .andReturn().getResponse();
                        status = res.getStatus();
                        bodyOut = res.getContentAsByteArray();
                    }
                } catch (Exception ex) {
                    status = 500;
                    bodyOut = ("{\"error\":\"" + ex.getClass().getSimpleName() + "\"}").getBytes(StandardCharsets.UTF_8);
                } finally {
                    SecurityContextHolder.clearContext();
                }
                exchange.getResponseHeaders().set("Content-Type", "application/json; charset=UTF-8");
                exchange.sendResponseHeaders(status, bodyOut.length);
                try (OutputStream os = exchange.getResponseBody()) { os.write(bodyOut); }
            });
            apiBridge.start();
            baseUrl = "http://127.0.0.1:" + apiBridge.getAddress().getPort();
        }

        void rebuildContext(PresetModelClient client) {
            if (webCtx != null) webCtx.close();
            ContextConfig.client = client;
            webCtx = new AnnotationConfigWebApplicationContext();
            webCtx.setServletContext(new MockServletContext());
            webCtx.register(ContextConfig.class);
            webCtx.refresh();
            mvc = MockMvcBuilders.webAppContextSetup(webCtx).build();
        }

        void close() {
            if (webCtx != null) webCtx.close();
            if (apiBridge != null) apiBridge.stop(0);
            if (modelStub != null) modelStub.stop(0);
        }
    }

    private static void setTestIdentity(String roleKey) {
        if (roleKey == null || roleKey.isEmpty()) {
            SecurityContextHolder.getContext().setAuthentication(
                new AnonymousAuthenticationToken("test", "anonymousUser", Collections.singletonList(new SimpleGrantedAuthority("ROLE_ANONYMOUS"))));
            return;
        }
        SysRole role = new SysRole(); role.setRoleKey(roleKey); role.setStatus("0");
        SysUser user = new SysUser(); user.setRoles(Collections.singletonList(role));
        LoginUser login = new LoginUser(user, Collections.emptySet());
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(login, null, Collections.emptyList()));
    }

    private static final class HttpRes {
        final int code;
        final JsonNode json;
        HttpRes(int code, JsonNode json) { this.code = code; this.json = json; }
    }

    private HttpRes post(String baseUrl, String role, String body) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(baseUrl + "/medical/guidelines/qa/preset").openConnection();
        try {
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setConnectTimeout(5000);
            conn.setReadTimeout(10000);
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            if (role != null) conn.setRequestProperty("X-Test-Role", role); // TEST ONLY, not production auth
            if (body != null) {
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                conn.setFixedLengthStreamingMode(bytes.length);
                try (OutputStream os = conn.getOutputStream()) { os.write(bytes); }
            }
            int code = conn.getResponseCode();
            InputStream in = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
            byte[] bytes = in == null ? new byte[0] : readAll(in);
            return new HttpRes(code, bytes.length == 0 ? null : JSON.readTree(bytes));
        } finally {
            conn.disconnect();
        }
    }

    @Test void realSocketEndToEndCaseAndCitationsAndZeroOutboundOnReject() throws Exception {
        Fixture fx = new Fixture(true);
        try {
            // 1. Doctor allowed path over real TCP sockets on both sides.
            HttpRes ok = post(fx.baseUrl, "doctor", "{\"caseId\":\"blue-starflower-basic\"}");
            assertEquals(200, ok.code, "body=" + ok.json);
            JsonNode d = ok.json.path("data");
            assertEquals("SUCCESS", d.path("status").asText());
            assertFalse(d.path("demo").asBoolean());
            assertEquals(1, d.path("citations").size());
            JsonNode c = d.path("citations").get(0);
            assertEquals("preset-blue-starflower-v1", c.path("documentId").asText());
            assertEquals("虚构蓝星花", c.path("title").asText());
            assertEquals("v1", c.path("version").asText());
            assertEquals("paragraph-1", c.path("fragmentId").asText());
            assertEquals("蓝色花朵", c.path("exactText").asText());
            assertEquals(1, fx.modelHits[0]);
            assertTrue(fx.lastModelBody[0].contains("蓝星花是什么？"));
            assertTrue(fx.lastModelBody[0].contains("preset-blue-starflower-v1"));

            // 2. Unauthorized roles over real TCP -> 403 and zero extra model requests.
            for (String role : new String[]{null, "patient", "admin"}) {
                assertEquals(403, post(fx.baseUrl, role, "{\"caseId\":\"blue-starflower-basic\"}").code);
            }
            // 3. Bad payloads over real TCP -> 400 and zero extra model requests.
            assertEquals(400, post(fx.baseUrl, "doctor", "{\"caseId\":\"blue-starflower-basic\",\"question\":\"肝癌\"}").code);
            assertEquals(400, post(fx.baseUrl, "doctor", "{\"caseId\":\"blue-starflower-basic\",\"url\":\"https://evil.example\"}").code);
            assertEquals(400, post(fx.baseUrl, "doctor", "{\"caseId\":\"unknown\"}").code);
            assertEquals(400, post(fx.baseUrl, "doctor", "{\"caseId\":\"blue-starflower-basic\",broken").code);
            assertEquals(1, fx.modelHits[0], "rejected requests must never reach model stub");

            // 4. Outbound disabled for same preset -> OUTBOUND_DISABLED, answer null, citations empty, model count unchanged.
            fx.rebuildContext(new FactoryPresetModelClient(false, "loopback-token", fx.modelUrl));
            HttpRes off = post(fx.baseUrl, "doctor", "{\"caseId\":\"blue-starflower-basic\"}");
            assertEquals(200, off.code);
            JsonNode offData = off.json.path("data");
            assertEquals("OUTBOUND_DISABLED", offData.path("status").asText());
            assertTrue(offData.path("answer").isNull());
            assertEquals(0, offData.path("citations").size());
            assertEquals(1, fx.modelHits[0], "outbound-disabled path must never reach model stub");
        } finally {
            fx.close();
            SecurityContextHolder.clearContext();
        }
    }

    private static byte[] readAll(InputStream in) throws java.io.IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[1024]; int n;
        while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
        return out.toByteArray();
    }
}
