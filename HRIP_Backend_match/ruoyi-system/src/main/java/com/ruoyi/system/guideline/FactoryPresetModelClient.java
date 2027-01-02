package com.ruoyi.system.guideline;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;

/**
 * Narrow HTTP model client for server-owned preset fictional cases.
 * Refuses before any socket I/O when outbound is disabled or server token config is absent/unsafe.
 * Sends only server-preset question and evidence snapshot to a server-configured endpoint.
 */
public final class FactoryPresetModelClient implements PresetModelClient {
    public static final String DEFAULT_TARGET = "https://ai.factory.pub/v1/chat/completions";
    public static final String USER_AGENT = "Ruoyi-MediTrust-Guideline/1.0";
    public static final String OUTBOUND_FLAG_ENV = "GUIDELINE_PRESET_OUTBOUND_ENABLED";
    public static final String API_KEY_ENV = "FACTORY_API_KEY";
    public static final String TOTAL_TIMEOUT_ENV = "GUIDELINE_PRESET_TOTAL_TIMEOUT_MS";
    public static final long DEFAULT_TOTAL_TIMEOUT_MILLIS = 5000L;
    private static final String MODEL = "gpt-5.6-luna";
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final ScheduledExecutorService DEADLINE_WATCHDOG = Executors.newSingleThreadScheduledExecutor(new ThreadFactory() {
        @Override public Thread newThread(Runnable task) {
            Thread thread = new Thread(task, "guideline-preset-http-deadline");
            thread.setDaemon(true);
            return thread;
        }
    });

    private final boolean outboundEnabled;
    private final String apiKey;
    private final String target;
    private final int connectTimeoutMs;
    private final int readTimeoutMs;
    private final long totalTimeoutMillis;

    public static FactoryPresetModelClient fromEnvironment() {
        return new FactoryPresetModelClient("true".equals(System.getenv(OUTBOUND_FLAG_ENV)),
                System.getenv(API_KEY_ENV), DEFAULT_TARGET, 5000, 10000, envTotalTimeoutMillis());
    }

    private static long envTotalTimeoutMillis() {
        String raw = System.getenv(TOTAL_TIMEOUT_ENV);
        if (raw != null) {
            try { return Long.parseLong(raw.trim()); } catch (NumberFormatException ignored) { }
        }
        return DEFAULT_TOTAL_TIMEOUT_MILLIS;
    }

    public FactoryPresetModelClient(boolean outboundEnabled, String apiKey, String target) {
        this(outboundEnabled, apiKey, target, 5000, 10000, DEFAULT_TOTAL_TIMEOUT_MILLIS);
    }

    public FactoryPresetModelClient(boolean outboundEnabled, String apiKey, String target, int connectTimeoutMs, int readTimeoutMs) {
        this(outboundEnabled, apiKey, target, connectTimeoutMs, readTimeoutMs,
                Math.max(DEFAULT_TOTAL_TIMEOUT_MILLIS, (long) connectTimeoutMs + readTimeoutMs));
    }

    public FactoryPresetModelClient(boolean outboundEnabled, String apiKey, String target, int connectTimeoutMs, int readTimeoutMs, long totalTimeoutMillis) {
        if (!isAllowedTarget(target)) throw new IllegalArgumentException("target is not an allowed outbound destination");
        if (connectTimeoutMs < 1 || readTimeoutMs < 1 || totalTimeoutMillis < 50 || totalTimeoutMillis > 120000) {
            throw new IllegalArgumentException("invalid timeout configuration");
        }
        this.outboundEnabled = outboundEnabled;
        this.apiKey = apiKey;
        this.target = target;
        this.connectTimeoutMs = connectTimeoutMs;
        this.readTimeoutMs = readTimeoutMs;
        this.totalTimeoutMillis = totalTimeoutMillis;
    }

    private static boolean isAllowedTarget(String target) {
        if (target == null || target.isEmpty()) return false;
        // The only remote destination is the exact controlled Factory endpoint. Any other https host
        // is rejected so a misconfigured target cannot receive the server-side bearer token.
        if (DEFAULT_TARGET.equals(target)) return true;
        if (target.indexOf('\\') >= 0 || target.indexOf('@') >= 0) return false;
        try {
            URI uri = new URI(target);
            if (!"http".equalsIgnoreCase(uri.getScheme()) || uri.isOpaque() || uri.getRawUserInfo() != null
                    || uri.getHost() == null || uri.getRawQuery() != null || uri.getRawFragment() != null) {
                return false;
            }
            String host = uri.getHost().toLowerCase(Locale.ROOT);
            boolean loopback = "127.0.0.1".equals(host) || "localhost".equals(host)
                    || "::1".equals(host) || "[::1]".equals(host);
            return loopback && "/v1/chat/completions".equals(uri.getRawPath())
                    && uri.getPort() >= 1 && uri.getPort() <= 65535;
        } catch (URISyntaxException ex) {
            return false;
        }
    }

    @Override
    public GuidelineService.Answer generate(GuidelinePresetCase presetCase) {
        if (!outboundEnabled) throw new PresetOutboundDisabledException("preset model outbound is disabled");
        if (apiKey == null || !apiKey.matches("[A-Za-z0-9!#$%&'*+.^_`|~-]+")) {
            throw new PresetOutboundDisabledException("preset model server token is missing or invalid");
        }
        HttpURLConnection connection = null;
        ScheduledFuture<?> deadlineDisconnect = null;
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(totalTimeoutMillis);
        try {
            byte[] request = buildRequestBody(presetCase);
            if (request.length > 8192) throw new IllegalStateException("preset request too large");
            connection = (HttpURLConnection) new URL(target).openConnection();
            final HttpURLConnection timedConnection = connection;
            deadlineDisconnect = DEADLINE_WATCHDOG.schedule(timedConnection::disconnect, totalTimeoutMillis, TimeUnit.MILLISECONDS);
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout((int) Math.max(1, Math.min(connectTimeoutMs, remainingMs(deadline))));
            connection.setReadTimeout((int) Math.max(1, Math.min(readTimeoutMs, remainingMs(deadline))));
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            connection.setRequestProperty("Authorization", "Bearer " + apiKey);
            connection.setRequestProperty("User-Agent", USER_AGENT);
            connection.setFixedLengthStreamingMode(request.length);
            try (OutputStream output = connection.getOutputStream()) { output.write(request); }
            connection.setReadTimeout((int) Math.max(1, Math.min(readTimeoutMs, remainingMs(deadline))));
            if (connection.getResponseCode() != 200) throw new IllegalStateException("upstream non-200");
            byte[] bytes;
            try (InputStream input = connection.getInputStream(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[4096]; int n; int total = 0;
                while (true) {
                    if (Thread.currentThread().isInterrupted() || System.nanoTime() >= deadline) {
                        throw new IllegalStateException("preset total timeout");
                    }
                    // Cap each socket read by remaining TOTAL budget so trickling bodies cannot extend the call.
                    connection.setReadTimeout((int) Math.max(1, Math.min(readTimeoutMs, remainingMs(deadline))));
                    n = input.read(buffer);
                    if (n == -1) break;
                    total += n;
                    if (total > 32768) throw new IllegalStateException("upstream response too large");
                    output.write(buffer, 0, n);
                }
                bytes = output.toByteArray();
            }
            if (System.nanoTime() >= deadline || Thread.currentThread().isInterrupted()) {
                throw new IllegalStateException("preset total timeout");
            }
            return parseEnvelope(bytes);
        } catch (PresetOutboundDisabledException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new IllegalStateException("preset model unavailable", ex);
        } finally {
            if (deadlineDisconnect != null) deadlineDisconnect.cancel(false);
            if (connection != null) connection.disconnect();
        }
    }

    private static long remainingMs(long deadline) {
        return Math.max(1, (deadline - System.nanoTime()) / 1_000_000L);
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
            if ((c.has("title") && !c.get("title").isNull() && !c.get("title").isTextual())
                    || (c.has("version") && !c.get("version").isNull() && !c.get("version").isTextual())) {
                throw new IllegalStateException("non-textual citation title/version");
            }
            String title = c.path("title").isTextual() ? c.path("title").textValue() : null;
            String version = c.path("version").isTextual() ? c.path("version").textValue() : null;
            String docId = c.path("documentId").textValue();
            String fragId = c.path("fragmentId").textValue();
            String exactText = c.path("exactText").textValue();
            if (docId.trim().isEmpty() || docId.length() > 128 || fragId.trim().isEmpty() || fragId.length() > 64
                    || exactText.trim().isEmpty() || exactText.length() > 4000
                    || (title != null && title.trim().isEmpty() || title != null && title.length() > 200)
                    || (version != null && version.trim().isEmpty() || version != null && version.length() > 100)) {
                throw new IllegalStateException("invalid citation field value or length");
            }
            parsed.add(new GuidelineService.Citation(docId, title, version, fragId, exactText));
        }
        return new GuidelineService.Answer(GuidelineService.Status.SUCCESS, text, parsed, false);
    }
}
