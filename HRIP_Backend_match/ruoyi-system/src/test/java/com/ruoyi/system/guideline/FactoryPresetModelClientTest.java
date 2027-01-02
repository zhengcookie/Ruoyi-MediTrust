package com.ruoyi.system.guideline;

import static org.junit.jupiter.api.Assertions.*;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class FactoryPresetModelClientTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private HttpServer server;

    @AfterEach void stop() { if (server != null) server.stop(0); }

    private String startStub(int status, String responseBody) throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            byte[] out = responseBody.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, out.length);
            try (OutputStream os = exchange.getResponseBody()) { os.write(out); }
        });
        server.start();
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/v1/chat/completions";
    }

    @Test void defaultDisabledAndMissingOrUnsafeConfigMakeZeroNetworkRequests() throws Exception {
        final int[] hits = {0};
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            hits[0]++;
            byte[] b = "{}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, b.length);
            exchange.getResponseBody().write(b);
            exchange.close();
        });
        server.start();
        String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1/chat/completions";
        GuidelineService service = new GuidelineService();

        // fromEnvironment() default off in test JVM (GUIDELINE_PRESET_OUTBOUND_ENABLED is not true).
        FactoryPresetModelClient fromEnv = FactoryPresetModelClient.fromEnvironment();
        assertEquals(GuidelineService.Status.OUTBOUND_DISABLED, service.askPreset("blue-starflower-basic", fromEnv).status);

        String[][] configs = {
            {"false", "valid-token-1"},
            {"true", null},
            {"true", ""},
            {"true", "bad token with space"},
            {"true", "token\r\nX-Injected: yes"},
            {"1", "valid-token-1"}
        };
        for (String[] cfg : configs) {
            FactoryPresetModelClient client = new FactoryPresetModelClient(Boolean.parseBoolean(cfg[0]) && "true".equals(cfg[0]), cfg[1], url);
            GuidelineService.Answer r = service.askPreset("blue-starflower-basic", client);
            assertEquals(GuidelineService.Status.OUTBOUND_DISABLED, r.status);
            assertNull(r.answer);
            assertTrue(r.citations.isEmpty());
        }
        assertEquals(0, hits[0], "disabled or unconfigured clients must never touch network");
    }

    @Test void enabledClientSendsOnlyFixedPresetFieldsWithExactHeaders() throws Exception {
        final String[] capturedBody = new String[1];
        final String[] capturedAuth = new String[1];
        final String[] capturedContentType = new String[1];
        final String[] capturedUserAgent = new String[1];
        final int[] hits = {0};
        String contentJson = "{\"answer\":\"蓝星花是虚构世界里的蓝色花朵。\",\"citations\":[{\"documentId\":\"preset-blue-starflower-v1\",\"fragmentId\":\"paragraph-1\",\"exactText\":\"蓝色花朵\"}]}";
        String envelope = "{\"choices\":[{\"message\":{\"content\":" + JSON.writeValueAsString(contentJson) + "}}]}";
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            hits[0]++;
            capturedAuth[0] = exchange.getRequestHeaders().getFirst("Authorization");
            capturedContentType[0] = exchange.getRequestHeaders().getFirst("Content-Type");
            capturedUserAgent[0] = exchange.getRequestHeaders().getFirst("User-Agent");
            capturedBody[0] = new String(readAll(exchange.getRequestBody()), StandardCharsets.UTF_8);
            byte[] out = envelope.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, out.length);
            try (OutputStream os = exchange.getResponseBody()) { os.write(out); }
        });
        server.start();
        String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1/chat/completions";

        FactoryPresetModelClient client = new FactoryPresetModelClient(true, "test-token_123", url);
        GuidelineService.Answer r = new GuidelineService().askPreset("blue-starflower-basic", client);
        assertEquals(GuidelineService.Status.SUCCESS, r.status, "expected success, got " + r.status);
        assertFalse(r.demo);
        assertEquals(1, r.citations.size());
        assertEquals("虚构蓝星花", r.citations.get(0).title);
        assertEquals("v1", r.citations.get(0).version);
        assertEquals("蓝色花朵", r.citations.get(0).quote);
        assertEquals(1, hits[0]);
        assertEquals("Bearer test-token_123", capturedAuth[0]);
        assertNotNull(capturedContentType[0]);
        assertTrue(capturedContentType[0].startsWith("application/json"));
        assertEquals("Ruoyi-MediTrust-Guideline/1.0", capturedUserAgent[0], "explicit User-Agent avoids Cloudflare Error 1010 default Java UA block");

        JsonNode sent = JSON.readTree(capturedBody[0]);
        assertEquals("gpt-5.6-luna", sent.path("model").asText());
        assertEquals(0, sent.path("temperature").asInt(-1));
        assertTrue(sent.path("messages").isArray());
        assertEquals(2, sent.path("messages").size());
        assertEquals("system", sent.path("messages").get(0).path("role").asText());
        assertEquals("user", sent.path("messages").get(1).path("role").asText());
        JsonNode payload = JSON.readTree(sent.path("messages").get(1).path("content").asText());
        assertEquals(2, payload.size(), "model payload must only contain preset question and evidence");
        assertEquals("蓝星花是什么？", payload.path("question").asText());
        assertEquals(1, payload.path("evidence").size());
        JsonNode ev = payload.path("evidence").get(0);
        assertEquals(3, ev.size());
        assertEquals("preset-blue-starflower-v1", ev.path("documentId").asText());
        assertEquals("paragraph-1", ev.path("fragmentId").asText());
        assertEquals("蓝星花是虚构世界中的一种蓝色花朵。", ev.path("text").asText());
    }

    @Test void fabricatedCitationFromRealHttpResponseIsRejectedWithoutEchoingAnswer() throws Exception {
        String fakeContent = "{\"answer\":\"这是编造的医学结论\",\"citations\":[{\"documentId\":\"preset-blue-starflower-v1\",\"fragmentId\":\"paragraph-1\",\"exactText\":\"能治癌症\"}]}";
        String envelope = "{\"choices\":[{\"message\":{\"content\":" + JSON.writeValueAsString(fakeContent) + "}}]}";
        String url = startStub(200, envelope);
        FactoryPresetModelClient client = new FactoryPresetModelClient(true, "tok", url);
        GuidelineService.Answer r = new GuidelineService().askPreset("blue-starflower-basic", client);
        assertEquals(GuidelineService.Status.INVALID_CITATION, r.status);
        assertNull(r.answer);
        assertTrue(r.citations.isEmpty());
    }

    @Test void upstreamErrorMalformedJsonOrTimeoutMapsToModelUnavailable() throws Exception {
        GuidelineService service = new GuidelineService();
        FactoryPresetModelClient err = new FactoryPresetModelClient(true, "tok", startStub(502, "{\"error\":\"upstream\"}"));
        assertEquals(GuidelineService.Status.MODEL_UNAVAILABLE, service.askPreset("blue-starflower-basic", err).status);
        server.stop(0); server = null;

        FactoryPresetModelClient badOuter = new FactoryPresetModelClient(true, "tok", startStub(200, "<html>not json</html>"));
        assertEquals(GuidelineService.Status.MODEL_UNAVAILABLE, service.askPreset("blue-starflower-basic", badOuter).status);
        server.stop(0); server = null;

        FactoryPresetModelClient badInner = new FactoryPresetModelClient(true, "tok",
            startStub(200, "{\"choices\":[{\"message\":{\"content\":\"not-json\"}}]}"));
        assertEquals(GuidelineService.Status.MODEL_UNAVAILABLE, service.askPreset("blue-starflower-basic", badInner).status);
        server.stop(0); server = null;

        // Empty citations array from a well-formed envelope is a citation failure, never success.
        FactoryPresetModelClient emptyCit = new FactoryPresetModelClient(true, "tok",
            startStub(200, "{\"choices\":[{\"message\":{\"content\":\"{\\\"answer\\\":\\\"无引用\\\",\\\"citations\\\":[]}\"}}]}"));
        GuidelineService.Answer r = service.askPreset("blue-starflower-basic", emptyCit);
        assertEquals(GuidelineService.Status.INVALID_CITATION, r.status);
        assertNull(r.answer);
        server.stop(0); server = null;

        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            try {
                Thread.sleep(800);
                byte[] out = "{}".getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, out.length);
                try (OutputStream os = exchange.getResponseBody()) { os.write(out); }
            } catch (Exception ignored) { exchange.close(); }
        });
        server.start();
        FactoryPresetModelClient slow = new FactoryPresetModelClient(true, "tok",
            "http://127.0.0.1:" + server.getAddress().getPort() + "/v1/chat/completions", 200, 200);
        assertEquals(GuidelineService.Status.MODEL_UNAVAILABLE, service.askPreset("blue-starflower-basic", slow).status);
    }

    @Test void nonHttpsNonLoopbackTargetRejectedToProtectBearerToken() {
        assertThrows(IllegalArgumentException.class, () -> new FactoryPresetModelClient(true, "tok", "http://evil.example.com/v1/chat/completions"));
    }

    @Test void onlyExactControlledFactoryTargetOrValidatedLoopbackHttpAllowed() {
        assertDoesNotThrow(() -> new FactoryPresetModelClient(false, "tok", FactoryPresetModelClient.DEFAULT_TARGET));
        assertDoesNotThrow(() -> new FactoryPresetModelClient(false, "tok", "http://127.0.0.1:18080/v1/chat/completions"));
        assertDoesNotThrow(() -> new FactoryPresetModelClient(false, "tok", "http://localhost:18080/v1/chat/completions"));
        assertDoesNotThrow(() -> new FactoryPresetModelClient(false, "tok", "http://[::1]:18080/v1/chat/completions"));

        String[] rejected = {
            "https://evil.example.com/v1/chat/completions",
            "https://ai.factory.pub.evil.example/v1/chat/completions",
            "https://user:pass@ai.factory.pub/v1/chat/completions",
            "https://ai.factory.pub/v1/chat/completions?redirect=https://evil.example",
            "https://ai.factory.pub/v1/chat/completions#fragment",
            "http://ai.factory.pub/v1/chat/completions",
            "http://127.0.0.1.evil.example:18080/v1/chat/completions",
            "http://localhost@evil.example:18080/v1/chat/completions",
            "http://127.0.0.1:0/v1/chat/completions",
            "http://127.0.0.1:18080?next=https://evil.example",
            "http://127.0.0.1:18080/",
            "http://127.0.0.1:18080/other",
            "http://127.0.0.1:18080/v1/chat/completions/",
            "http://localhost:18080/v1/chat/completions;x=1",
            "http://[::1]:18080/v1/chat%2Fcompletions",
            "https://ai.factory.pub\\@evil.example/v1/chat/completions",
            ""
        };
        for (String target : rejected) {
            IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                    () -> new FactoryPresetModelClient(false, "tok", target), target);
            assertFalse(ex.getMessage().contains("evil.example"), "error must not echo rejected target");
            assertFalse(ex.getMessage().contains("tok"), "error must not echo token");
        }
    }

    private static byte[] readAll(InputStream in) throws java.io.IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[1024]; int n;
        while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
        return out.toByteArray();
    }
}
