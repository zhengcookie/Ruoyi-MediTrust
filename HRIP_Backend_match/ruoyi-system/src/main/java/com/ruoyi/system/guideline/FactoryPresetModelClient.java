package com.ruoyi.system.guideline;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;

/**
 * Narrow HTTP model client for server-owned preset fictional cases.
 * Refuses before any socket I/O when outbound is disabled or server token config is absent/unsafe.
 * Sends only server-preset question and evidence snapshot to a server-configured endpoint.
 */
public final class FactoryPresetModelClient implements PresetModelClient {
    public static final String DEFAULT_TARGET = "https://ai.factory.pub/v1/chat/completions";
    public static final String OUTBOUND_FLAG_ENV = "GUIDELINE_PRESET_OUTBOUND_ENABLED";
    public static final String API_KEY_ENV = "FACTORY_API_KEY";
    private static final String MODEL = "gpt-5.6-luna";
    private static final ObjectMapper JSON = new ObjectMapper();

    private final boolean outboundEnabled;
    private final String apiKey;
    private final String target;
    private final int connectTimeoutMs;
    private final int readTimeoutMs;

    public static FactoryPresetModelClient fromEnvironment() {
        return new FactoryPresetModelClient("true".equals(System.getenv(OUTBOUND_FLAG_ENV)),
                System.getenv(API_KEY_ENV), DEFAULT_TARGET);
    }

    public FactoryPresetModelClient(boolean outboundEnabled, String apiKey, String target) {
        this(outboundEnabled, apiKey, target, 5000, 10000);
    }

    public FactoryPresetModelClient(boolean outboundEnabled, String apiKey, String target, int connectTimeoutMs, int readTimeoutMs) {
        if (!isAllowedTarget(target)) throw new IllegalArgumentException("target must be https or loopback http");
        this.outboundEnabled = outboundEnabled;
        this.apiKey = apiKey;
        this.target = target;
        this.connectTimeoutMs = connectTimeoutMs;
        this.readTimeoutMs = readTimeoutMs;
    }

    private static boolean isAllowedTarget(String target) {
        if (target == null) return false;
        if (target.startsWith("https://")) return true;
        return target.startsWith("http://127.0.0.1:") || target.startsWith("http://localhost:")
                || target.startsWith("http://[::1]:");
    }

    @Override
    public GuidelineService.Answer generate(GuidelinePresetCase presetCase) {
        if (!outboundEnabled) throw new PresetOutboundDisabledException("preset model outbound is disabled");
        if (apiKey == null || !apiKey.matches("[A-Za-z0-9!#$%&'*+.^_`|~-]+")) {
            throw new PresetOutboundDisabledException("preset model server token is missing or invalid");
        }
        HttpURLConnection connection = null;
        try {
            byte[] request = buildRequestBody(presetCase);
            if (request.length > 8192) throw new IllegalStateException("preset request too large");
            connection = (HttpURLConnection) new URL(target).openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(connectTimeoutMs);
            connection.setReadTimeout(readTimeoutMs);
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            connection.setRequestProperty("Authorization", "Bearer " + apiKey);
            connection.setFixedLengthStreamingMode(request.length);
            try (OutputStream output = connection.getOutputStream()) { output.write(request); }
            if (connection.getResponseCode() != 200) throw new IllegalStateException("upstream non-200");
            byte[] bytes;
            try (InputStream input = connection.getInputStream(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[4096]; int n; int total = 0;
                while ((n = input.read(buffer)) != -1) {
                    total += n;
                    if (total > 32768) throw new IllegalStateException("upstream response too large");
                    output.write(buffer, 0, n);
                }
                bytes = output.toByteArray();
            }
            return parseEnvelope(bytes);
        } catch (PresetOutboundDisabledException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new IllegalStateException("preset model unavailable", ex);
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private byte[] buildRequestBody(GuidelinePresetCase presetCase) throws Exception {
        ObjectNode body = JSON.createObjectNode();
        body.put("model", MODEL);
        body.put("temperature", 0);
        ArrayNode messages = body.putArray("messages");
        ObjectNode system = messages.addObject();
        system.put("role", "system");
        system.put("content", "Only use the provided fictional preset evidence. Return JSON with answer (string) and citations (array). Each citation must contain documentId, fragmentId and exactText copied verbatim from evidence.");
        ObjectNode user = messages.addObject();
        user.put("role", "user");
        ObjectNode payload = JSON.createObjectNode();
        payload.put("question", presetCase.question);
        ArrayNode docs = payload.putArray("evidence");
        for (GuidelineService.Document d : presetCase.evidence) {
            for (GuidelineService.Fragment f : d.fragments) {
                ObjectNode item = docs.addObject();
                item.put("documentId", d.id);
                item.put("fragmentId", f.id);
                item.put("text", f.text);
            }
        }
        user.put("content", JSON.writeValueAsString(payload));
        return JSON.writeValueAsBytes(body);
    }

    private GuidelineService.Answer parseEnvelope(byte[] bytes) throws Exception {
        JsonNode root = JSON.readTree(bytes);
        if (root == null) throw new IllegalStateException("empty response");
        JsonNode content = root.path("choices").path(0).path("message").path("content");
        if (!content.isTextual() || content.textValue().length() > 16000) throw new IllegalStateException("missing content");
        JsonNode answer = JSON.readTree(content.textValue());
        if (answer == null || !answer.path("answer").isTextual() || !answer.path("citations").isArray()) {
            throw new IllegalStateException("invalid model content shape");
        }
        String text = answer.path("answer").textValue();
        JsonNode citations = answer.path("citations");
        if (text.length() > 8000 || citations.size() > 20) throw new IllegalStateException("model content too large");
        List<GuidelineService.Citation> parsed = new ArrayList<>();
        for (JsonNode c : citations) {
            if (c == null || !c.path("documentId").isTextual() || !c.path("fragmentId").isTextual() || !c.path("exactText").isTextual()) {
                throw new IllegalStateException("malformed citation");
            }
            // Carry optional model-supplied title/version through so snapshot verification rejects wrong claims;
            // omitted values stay null and are backfilled from the snapshot in GuidelineService.askPreset.
            String title = c.path("title").isTextual() ? c.path("title").textValue() : null;
            String version = c.path("version").isTextual() ? c.path("version").textValue() : null;
            parsed.add(new GuidelineService.Citation(c.path("documentId").textValue(), title, version,
                    c.path("fragmentId").textValue(), c.path("exactText").textValue()));
        }
        return new GuidelineService.Answer(GuidelineService.Status.SUCCESS, text, parsed, false);
    }
}
