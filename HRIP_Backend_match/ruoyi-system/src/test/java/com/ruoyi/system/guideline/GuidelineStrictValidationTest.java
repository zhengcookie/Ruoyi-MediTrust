package com.ruoyi.system.guideline;

import static org.junit.jupiter.api.Assertions.*;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class GuidelineStrictValidationTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private HttpServer server;

    @AfterEach void stop() { if (server != null) server.stop(0); }

    private String stubUrl(String content) throws Exception {
        String envelope = "{\"choices\":[{\"message\":{\"content\":" + JSON.writeValueAsString(content) + "}}]}";
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            byte[] out = envelope.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, out.length);
            try (OutputStream os = exchange.getResponseBody()) { os.write(out); }
        });
        server.start();
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/v1/chat/completions";
    }

    @Test void malformedOrOversizedAnswerShapeNeverReturnsAnswerOrCitations() throws Exception {
        GuidelineService service = new GuidelineService();
        String[] badContents = {
            "{\"answer\":12345,\"citations\":[{\"documentId\":\"preset-blue-starflower-v1\",\"fragmentId\":\"paragraph-1\",\"exactText\":\"蓝星花\"}]}",
            "{\"answer\":\"   \",\"citations\":[{\"documentId\":\"preset-blue-starflower-v1\",\"fragmentId\":\"paragraph-1\",\"exactText\":\"蓝星花\"}]}",
            "{\"answer\":\"" + repeat('啊', 8001) + "\",\"citations\":[{\"documentId\":\"preset-blue-starflower-v1\",\"fragmentId\":\"paragraph-1\",\"exactText\":\"蓝星花\"}]}",
            "{\"answer\":\"答\",\"citations\":{}}",
            "{\"answer\":\"答\",\"citations\":[{\"documentId\":123,\"fragmentId\":\"paragraph-1\",\"exactText\":\"蓝星花\"}]}",
            "{\"answer\":\"答\",\"citations\":[{\"documentId\":\"preset-blue-starflower-v1\",\"fragmentId\":\"  \",\"exactText\":\"蓝星花\"}]}",
            "{\"answer\":\"答\",\"citations\":[{\"documentId\":\"preset-blue-starflower-v1\",\"fragmentId\":\"paragraph-1\",\"exactText\":\"\"}]}",
            "{\"answer\":\"答\",\"citations\":[{\"documentId\":\"preset-blue-starflower-v1\",\"fragmentId\":\"paragraph-1\",\"exactText\":\"" + repeat('a', 4001) + "\"}]}",
            "{\"answer\":\"答\",\"citations\":[{\"documentId\":\"preset-blue-starflower-v1\",\"version\":\"\",\"fragmentId\":\"paragraph-1\",\"exactText\":\"蓝星花\"}]}",
            "{\"answer\":\"答\",\"citations\":[{\"documentId\":\"preset-blue-starflower-v1\",\"version\":99,\"fragmentId\":\"paragraph-1\",\"exactText\":\"蓝星花\"}]}"
        };
        for (String content : badContents) {
            if (server != null) { server.stop(0); server = null; }
            FactoryPresetModelClient client = new FactoryPresetModelClient(true, "tok", stubUrl(content));
            GuidelineService.Answer r = service.askPreset("blue-starflower-basic", client);
            assertNotEquals(GuidelineService.Status.SUCCESS, r.status, "must reject: " + content.substring(0, Math.min(80, content.length())));
            assertNull(r.answer, "answer must be null on rejection");
            assertTrue(r.citations.isEmpty(), "citations must be empty on rejection");
            assertFalse(r.demo);
        }
    }

    @Test void wrongFragmentOrWrongVersionOrNonSubsetQuoteRejectedAtServiceBoundary() {
        GuidelineService service = new GuidelineService();
        GuidelineService.Answer wrongFrag = service.askPreset("blue-starflower-basic", preset ->
            new GuidelineService.Answer(GuidelineService.Status.SUCCESS, "答",
                java.util.Collections.singletonList(new GuidelineService.Citation("preset-blue-starflower-v1", "虚构蓝星花", "v1", "paragraph-99", "蓝星花")), false));
        assertEquals(GuidelineService.Status.INVALID_CITATION, wrongFrag.status);
        assertNull(wrongFrag.answer);

        GuidelineService.Answer wrongVer = service.askPreset("blue-starflower-basic", preset ->
            new GuidelineService.Answer(GuidelineService.Status.SUCCESS, "答",
                java.util.Collections.singletonList(new GuidelineService.Citation("preset-blue-starflower-v1", "虚构蓝星花", "v2", "paragraph-1", "蓝星花")), false));
        assertEquals(GuidelineService.Status.INVALID_CITATION, wrongVer.status);
        assertNull(wrongVer.answer);

        GuidelineService.Answer fabricatedQuote = service.askPreset("blue-starflower-basic", preset ->
            new GuidelineService.Answer(GuidelineService.Status.SUCCESS, "答",
                java.util.Collections.singletonList(new GuidelineService.Citation("preset-blue-starflower-v1", "虚构蓝星花", "v1", "paragraph-1", "蓝色 花朵")), false));
        assertEquals(GuidelineService.Status.INVALID_CITATION, fabricatedQuote.status);
        assertNull(fabricatedQuote.answer);
    }

    private static String repeat(char c, int n) {
        char[] a = new char[n]; java.util.Arrays.fill(a, c); return new String(a);
    }
}
