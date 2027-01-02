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
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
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

class GuidelinePresetResilienceMvcTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    @Configuration @EnableWebMvc @EnableGlobalMethodSecurity(prePostEnabled = true)
    static class TestContext {
        static GuidelineService service;
        static PresetModelClient client;
        @Bean GuidelineService guidelineService() { return service; }
        @Bean GuidelineSecurity guidelineSecurity() { return new GuidelineSecurity((login, key) -> GuidelineSecurity.hasEnabledRole(login.getUser().getRoles(), key)); }
        @Bean GuidelineController guidelineController(GuidelineService s) { return new GuidelineController(s, client); }
        @Bean Denied denied() { return new Denied(); }
    }
    @RestControllerAdvice static class Denied {
        @ExceptionHandler(AccessDeniedException.class)
        @ResponseStatus(org.springframework.http.HttpStatus.FORBIDDEN)
        void forbidden() { }
    }

    private HttpServer modelStub;
    private final AtomicInteger modelHits = new AtomicInteger();
    private final AtomicInteger activeHandlers = new AtomicInteger();
    private final AtomicInteger peakHandlers = new AtomicInteger();
    private final AtomicInteger activeModelCalls = new AtomicInteger();
    private final AtomicInteger peakModelCalls = new AtomicInteger();
    private volatile long stubDelayMs = 3000;
    private GuidelineService service;
    private AnnotationConfigWebApplicationContext context;
    private MockMvc mvc;

    @BeforeEach void setup() throws Exception {
        modelHits.set(0); activeHandlers.set(0); peakHandlers.set(0);
        stubDelayMs = 3000;
        modelStub = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        ExecutorService pool = Executors.newCachedThreadPool(r -> { Thread t = new Thread(r); t.setDaemon(true); return t; });
        modelStub.setExecutor(pool);
        String content = "{\"answer\":\"蓝星花是虚构蓝色花朵。\",\"citations\":[{\"documentId\":\"preset-blue-starflower-v1\",\"fragmentId\":\"paragraph-1\",\"exactText\":\"蓝色花朵\"}]}";
        String envelope = "{\"choices\":[{\"message\":{\"content\":" + JSON.writeValueAsString(content) + "}}]}";
        modelStub.createContext("/v1/chat/completions", ex -> {
            int cur = activeHandlers.incrementAndGet();
            peakHandlers.accumulateAndGet(cur, Math::max);
            modelHits.incrementAndGet();
            try {
                Thread.sleep(stubDelayMs);
                byte[] out = envelope.getBytes(StandardCharsets.UTF_8);
                ex.getResponseHeaders().set("Content-Type", "application/json");
                ex.sendResponseHeaders(200, out.length);
                try (OutputStream os = ex.getResponseBody()) { os.write(out); }
            } catch (Exception ignored) {
            } finally {
                activeHandlers.decrementAndGet();
                ex.close();
            }
        });
        modelStub.start();
        String url = "http://127.0.0.1:" + modelStub.getAddress().getPort() + "/v1/chat/completions";
        service = new GuidelineService(2, 4, 1200);
        TestContext.service = service;
        final PresetModelClient delegate = new FactoryPresetModelClient(true, "test-token", url, 200, 300, 450);
        // Measure exact concurrent model calls at the service->client seam (stub sleeping threads linger past client disconnect).
        TestContext.client = preset -> {
            int cur = activeModelCalls.incrementAndGet();
            peakModelCalls.accumulateAndGet(cur, Math::max);
            try { return delegate.generate(preset); }
            finally { activeModelCalls.decrementAndGet(); }
        };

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
        service.shutdownPresetExecutor();
    }

    private MockHttpServletResponse call(String role) throws Exception {
        setRole(role);
        try {
            return mvc.perform(post("/medical/guidelines/qa/preset")
                .contentType("application/json").content("{\"caseId\":\"blue-starflower-basic\"}")).andReturn().getResponse();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private void setRole(String role) {
        if ("anonymous".equals(role)) {
            SecurityContextHolder.getContext().setAuthentication(
                new AnonymousAuthenticationToken("t", "anonymousUser", Collections.singletonList(new SimpleGrantedAuthority("ROLE_ANONYMOUS"))));
            return;
        }
        SysRole r = new SysRole(); r.setRoleKey(role); r.setStatus("0");
        SysUser u = new SysUser(); u.setRoles(Collections.singletonList(r));
        SecurityContextHolder.getContext().setAuthentication(
            new UsernamePasswordAuthenticationToken(new LoginUser(u, Collections.emptySet()), null, Collections.emptyList()));
    }

    @Test void stallThroughHttpBoundsLatencyAndUpstreamConcurrencyAndRecovers() throws Exception {
        // Unauthorized roles never reach model even under fault.
        for (String r : new String[]{"anonymous", "patient", "admin"}) {
            assertEquals(403, call(r).getStatus(), "role " + r + " must be 403");
        }
        assertEquals(0, modelHits.get());

        ExecutorService callers = Executors.newFixedThreadPool(8);
        List<Future<MockHttpServletResponse>> fs = new ArrayList<>();
        long t0 = System.nanoTime();
        for (int i = 0; i < 8; i++) fs.add(callers.submit(() -> call("doctor")));
        int nonSuccess = 0, ok = 0;
        for (Future<MockHttpServletResponse> f : fs) {
            MockHttpServletResponse res = f.get(4, TimeUnit.SECONDS);
            assertEquals(200, res.getStatus());
            JsonNode d = JSON.readTree(res.getContentAsByteArray()).path("data");
            String status = d.path("status").asText();
            if ("SUCCESS".equals(status)) ok++; else {
                nonSuccess++;
                assertTrue(d.path("answer").isNull() || !d.path("answer").isTextual(), "failed result must carry null answer");
            }
            assertTrue("MODEL_UNAVAILABLE".equals(status) || "OVERLOADED".equals(status) || "INVALID_CITATION".equals(status), "unexpected status " + status);
        }
        long elapsedMs = (System.nanoTime() - t0) / 1_000_000L;
        callers.shutdownNow();

        assertEquals(0, ok, "all calls against 3s stall must fail, never succeed");
        assertEquals(8, nonSuccess);
        assertTrue(elapsedMs < 3000, "total timeout budget must keep HTTP batch well below 3s stub stall, took " + elapsedMs + "ms");
        assertTrue(peakModelCalls.get() <= 2, "service concurrency cap 2 exceeded at model client seam: peak=" + peakModelCalls.get());
        assertTrue(modelHits.get() <= 8, "no runaway retries");

        // Active worker capacity and queued capacity must release promptly.
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        while ((service.activePresetModelCalls() > 0 || service.queuedPresetModelCalls() > 0) && System.nanoTime() < deadline) Thread.sleep(20);
        assertEquals(0, service.activePresetModelCalls());
        assertEquals(0, service.queuedPresetModelCalls());

        // Fault clears: next call completes QA end-to-end with verified citation fields.
        stubDelayMs = 1;
        MockHttpServletResponse recovered = call("doctor");
        assertEquals(200, recovered.getStatus());
        JsonNode d = JSON.readTree(recovered.getContentAsByteArray()).path("data");
        assertEquals("SUCCESS", d.path("status").asText(), "body=" + recovered.getContentAsString());
        assertEquals(1, d.path("citations").size());
        assertEquals("preset-blue-starflower-v1", d.path("citations").get(0).path("documentId").asText());
        assertEquals("v1", d.path("citations").get(0).path("version").asText());
        assertEquals("蓝色花朵", d.path("citations").get(0).path("exactText").asText());
    }
}
