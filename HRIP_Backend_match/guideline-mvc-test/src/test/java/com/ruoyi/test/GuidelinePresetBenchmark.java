package com.ruoyi.test;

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
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockServletContext;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableGlobalMethodSecurity;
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
 * Benchmark harness for A (#147). Run manually via main(); not picked up by Surefire.
 * Measures local machine baseline only; deployment performance thresholds are not decided in A.
 * Uses only loopback HTTP stub and in-memory services: no DB, Redis, chain or external network.
 */
public final class GuidelinePresetBenchmark {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final byte[] PRESET_REQ = "{\"caseId\":\"blue-starflower-basic\"}".getBytes(StandardCharsets.UTF_8);

    @Configuration @EnableWebMvc @EnableGlobalMethodSecurity(prePostEnabled = true)
    static class Cfg {
        static PresetModelClient presetClient;
        static GuidelineService sharedService;
        @Bean GuidelineService guidelineService() {
            if (sharedService == null) sharedService = new GuidelineService();
            return sharedService;
        }
        @Bean GuidelineSecurity guidelineSecurity() { return new GuidelineSecurity((login, key) -> GuidelineSecurity.hasEnabledRole(login.getUser().getRoles(), key)); }
        @Bean GuidelineController guidelineController(GuidelineService s) { return new GuidelineController(s, presetClient); }
        @Bean Denied denied() { return new Denied(); }
    }
    @RestControllerAdvice static class Denied {
        @ExceptionHandler(AccessDeniedException.class)
        @ResponseStatus(org.springframework.http.HttpStatus.FORBIDDEN)
        void forbidden() { }
    }

    public static void main(String[] args) throws Exception {
        System.out.println("env.os=" + System.getProperty("os.name") + " " + System.getProperty("os.version"));
        System.out.println("env.java=" + System.getProperty("java.version") + " (" + System.getProperty("java.vendor") + ")");
        System.out.println("env.cores=" + Runtime.getRuntime().availableProcessors());

        GuidelineService svc = new GuidelineService();
        svc.add("虚构规范", "虚构机构", "v1", "Monitor diabetes carefully.");
        Cfg.sharedService = svc;

        String answerContent = "{\"answer\":\"蓝星花是虚构蓝色花朵。\",\"citations\":[{\"documentId\":\"preset-blue-starflower-v1\",\"fragmentId\":\"paragraph-1\",\"exactText\":\"蓝色花朵\"}]}";
        String envelope = "{\"choices\":[{\"message\":{\"content\":" + JSON.writeValueAsString(answerContent) + "}}]}";
        HttpServer modelStub = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        ExecutorService stubPool = Executors.newCachedThreadPool();
        modelStub.setExecutor(stubPool);
        modelStub.createContext("/v1/chat/completions", ex -> {
            byte[] b = envelope.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().set("Content-Type", "application/json");
            ex.sendResponseHeaders(200, b.length);
            try (OutputStream os = ex.getResponseBody()) { os.write(b); }
        });
        modelStub.start();
        String modelUrl = "http://127.0.0.1:" + modelStub.getAddress().getPort() + "/v1/chat/completions";

        PresetModelClient instantClient = preset -> new GuidelineService.Answer(GuidelineService.Status.SUCCESS, "蓝星花是虚构蓝色花朵。",
                Collections.singletonList(new GuidelineService.Citation("preset-blue-starflower-v1", null, null, "paragraph-1", "蓝色花朵")), false);

        MockMvc mvcInstant = buildMvc(instantClient);
        MockMvc mvcHttpClient = buildMvc(new FactoryPresetModelClient(true, "bench-token", modelUrl));
        MockMvc mvcDisabled = buildMvc(new FactoryPresetModelClient(false, "bench-token", modelUrl));

        for (int c : new int[]{1, 2, 4, 8}) runMvcScenario("legacy /qa demo=true", mvcInstant, "{\"question\":\"diabetes\",\"demo\":true}".getBytes(StandardCharsets.UTF_8), "/medical/guidelines/qa", c);
        for (int c : new int[]{1, 2, 4, 8}) runMvcScenario("legacy /qa demo=false (unconfigured)", mvcInstant, "{\"question\":\"diabetes\",\"demo\":false}".getBytes(StandardCharsets.UTF_8), "/medical/guidelines/qa", c);
        for (int c : new int[]{1, 2, 4, 8}) runMvcScenario("preset /qa/preset (instant model seam)", mvcInstant, PRESET_REQ, "/medical/guidelines/qa/preset", c);
        for (int c : new int[]{1, 2, 4, 8}) runMvcScenario("preset /qa/preset (loopback HTTP model)", mvcHttpClient, PRESET_REQ, "/medical/guidelines/qa/preset", c);
        runMvcScenario("preset /qa/preset OUTBOUND_DISABLED", mvcDisabled, PRESET_REQ, "/medical/guidelines/qa/preset", 4);

        // Real socket HTTP -> loopback API bridge -> Spring MVC -> loopback model stub
        Cfg.presetClient = new FactoryPresetModelClient(true, "bench-token", modelUrl);
        final MockMvc bridgeMvc = buildMvc(Cfg.presetClient);
        HttpServer bridge = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        ExecutorService bridgePool = Executors.newCachedThreadPool();
        bridge.setExecutor(bridgePool);
        bridge.createContext("/", ex -> {
            SysRole role = new SysRole(); role.setRoleKey("doctor"); role.setStatus("0");
            SysUser user = new SysUser(); user.setRoles(Collections.singletonList(role));
            SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(new LoginUser(user, Collections.emptySet()), null, Collections.emptyList()));
            int status = 500;
            byte[] b;
            try {
                MockHttpServletResponse res = bridgeMvc.perform(MockMvcRequestBuilders.post("/medical/guidelines/qa/preset").contentType("application/json; charset=UTF-8").content(readAll(ex.getRequestBody()))).andReturn().getResponse();
                status = res.getStatus();
                b = res.getContentAsByteArray();
            } catch (Exception ex2) {
                b = "{}".getBytes(StandardCharsets.UTF_8);
            } finally { SecurityContextHolder.clearContext(); }
            ex.getResponseHeaders().set("Content-Type", "application/json; charset=UTF-8");
            ex.sendResponseHeaders(status, b.length);
            try (OutputStream os = ex.getResponseBody()) { os.write(b); }
        });
        bridge.start();
        String baseUrl = "http://127.0.0.1:" + bridge.getAddress().getPort() + "/medical/guidelines/qa/preset";
        for (int c : new int[]{1, 2, 4, 8}) runSocketScenario("preset real-socket bridge + loopback HTTP model", baseUrl, c);

        bridge.stop(0);
        bridgePool.shutdownNow();
        modelStub.stop(0);
        stubPool.shutdownNow();
    }

    private static MockMvc buildMvc(PresetModelClient client) {
        Cfg.presetClient = client;
        AnnotationConfigWebApplicationContext ctx = new AnnotationConfigWebApplicationContext();
        ctx.setServletContext(new MockServletContext());
        ctx.register(Cfg.class);
        ctx.refresh();
        return MockMvcBuilders.webAppContextSetup(ctx).build();
    }

    private static void runMvcScenario(String name, MockMvc mvc, byte[] body, String path, int concurrency) throws Exception {
        int n = 4000;
        ExecutorService pool = Executors.newFixedThreadPool(concurrency);
        for (int i = 0; i < 300; i++) onceMvc(mvc, path, body);
        long[] times = new long[n];
        long start = System.nanoTime();
        List<Future<long[]>> fs = new ArrayList<>();
        for (int t = 0; t < concurrency; t++) {
            fs.add(pool.submit(() -> {
                long[] local = new long[n / concurrency];
                for (int j = 0; j < local.length; j++) {
                    long t0 = System.nanoTime();
                    onceMvc(mvc, path, body);
                    local[j] = System.nanoTime() - t0;
                }
                return local;
            }));
        }
        int pos = 0;
        for (Future<long[]> f : fs) { long[] arr = f.get(); System.arraycopy(arr, 0, times, pos, arr.length); pos += arr.length; }
        long elapsed = System.nanoTime() - start;
        pool.shutdownNow();
        print(name, concurrency, n, elapsed, times);
    }

    private static void runSocketScenario(String name, String url, int concurrency) throws Exception {
        int n = 600;
        ExecutorService pool = Executors.newFixedThreadPool(concurrency);
        for (int i = 0; i < 20; i++) onceSocket(url);
        long[] times = new long[n];
        long start = System.nanoTime();
        List<Future<long[]>> fs = new ArrayList<>();
        for (int t = 0; t < concurrency; t++) {
            fs.add(pool.submit(() -> {
                long[] local = new long[n / concurrency];
                for (int j = 0; j < local.length; j++) {
                    long t0 = System.nanoTime();
                    onceSocket(url);
                    local[j] = System.nanoTime() - t0;
                }
                return local;
            }));
        }
        int pos = 0;
        for (Future<long[]> f : fs) { long[] arr = f.get(); System.arraycopy(arr, 0, times, pos, arr.length); pos += arr.length; }
        long elapsed = System.nanoTime() - start;
        pool.shutdownNow();
        print(name, concurrency, n, elapsed, times);
    }

    private static void onceMvc(MockMvc mvc, String path, byte[] body) throws Exception {
        SysRole role = new SysRole(); role.setRoleKey("doctor"); role.setStatus("0");
        SysUser user = new SysUser(); user.setRoles(Collections.singletonList(role));
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(new LoginUser(user, Collections.emptySet()), null, Collections.emptyList()));
        try {
            int status = mvc.perform(MockMvcRequestBuilders.post(path).contentType("application/json").content(body)).andReturn().getResponse().getStatus();
            if (status != 200) throw new IllegalStateException("status=" + status);
        } finally { SecurityContextHolder.clearContext(); }
    }

    private static void onceSocket(String url) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        try {
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            conn.setFixedLengthStreamingMode(PRESET_REQ.length);
            try (OutputStream os = conn.getOutputStream()) { os.write(PRESET_REQ); }
            if (conn.getResponseCode() != 200) throw new IllegalStateException("http=" + conn.getResponseCode());
            try (InputStream in = conn.getInputStream()) { while (in.read() != -1) { } }
        } finally { conn.disconnect(); }
    }

    private static void print(String name, int concurrency, int n, long elapsedNs, long[] times) {
        Arrays.sort(times);
        double rps = n / (elapsedNs / 1e9);
        double mean = 0; for (long t : times) mean += t;
        mean = mean / n / 1e6;
        System.out.printf("RESULT scenario=%s concurrency=%d n=%d rps=%.1f mean_ms=%.3f p50_ms=%.3f p95_ms=%.3f p99_ms=%.3f max_ms=%.3f%n",
                name, concurrency, n, rps, mean,
                times[(int) (n * 0.5)] / 1e6, times[(int) (n * 0.95)] / 1e6, times[(int) (n * 0.99)] / 1e6, times[n - 1] / 1e6);
    }

    private static byte[] readAll(InputStream in) throws java.io.IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] b = new byte[4096]; int n;
        while ((n = in.read(b)) != -1) out.write(b, 0, n);
        return out.toByteArray();
    }
}
