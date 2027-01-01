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
import java.util.concurrent.Future;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

public final class FactoryFictionalDemo {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String QUESTION = "蓝星花是什么？";
    private static final String TEXT = "蓝星花是虚构世界中的一种蓝色花朵。";
    private static final String TARGET = "https://ai.factory.pub/v1/chat/completions";
    private static final ThreadPoolExecutor REQUESTS = new ThreadPoolExecutor(0, 4, 30, TimeUnit.SECONDS,
            new SynchronousQueue<>(), task -> {
                Thread thread = new Thread(task, "fictional-model-request");
                thread.setDaemon(true);
                return thread;
            });
    private FactoryFictionalDemo() { }

    public static void main(String[] args) {
        System.exit(execute(System.getenv("FACTORY_FICTIONAL_DEMO_ENABLED"), System.getenv("FACTORY_API_KEY"), TARGET));
    }

    static int execute(String enabled, String token, String target) {
        if (!"true".equals(enabled)) {
            System.out.println("Fictional model demo disabled.");
            return 1;
        }
        if (token == null || !token.matches("[A-Za-z0-9!#$%&'*+.^_`|~-]+")) {
            System.out.println("Fictional model demo unavailable.");
            return 1;
        }
        GuidelineService.Answer result = run(target, token);
        System.out.println("Fictional model demo status: " + result.status);
        return result.status == GuidelineService.Status.SUCCESS ? 0 : 1;
    }

    static GuidelineService.Answer run(String target, String token) {
        return run(target, token, 10000);
    }

    static GuidelineService.Answer run(String target, String token, long timeoutMillis) {
        GuidelineService service = new GuidelineService();
        service.add("虚构蓝星花", "虚构示例", "1", TEXT);
        return service.ask(QUESTION, (question, evidence) -> {
            Future<GuidelineService.Answer> future = REQUESTS.submit(() -> generate(target, token, question, evidence));
            try {
                return future.get(timeoutMillis, TimeUnit.MILLISECONDS);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Fictional model unavailable");
            } catch (Exception ex) {
                throw new IllegalStateException("Fictional model unavailable");
            } finally {
                future.cancel(true);
            }
        }, false);
    }

    private static GuidelineService.Answer generate(String target, String token, String question, List<GuidelineService.Document> evidence) {
        HttpURLConnection connection = null;
        try {
            ObjectNode body = JSON.createObjectNode();
            body.put("model", "gpt-5.6-luna");
            body.put("temperature", 0);
            ArrayNode messages = body.putArray("messages");
            ObjectNode system = messages.addObject();
            system.put("role", "system");
            system.put("content", "Only use the fictional evidence. Return JSON with answer and citations array. Each citation must contain documentId, fragmentId, exactText copied from evidence.");
            ObjectNode user = messages.addObject();
            user.put("role", "user");
            ObjectNode payload = JSON.createObjectNode();
            payload.put("question", question);
            ArrayNode docs = payload.putArray("evidence");
            for (GuidelineService.Document d : evidence) {
                for (GuidelineService.Fragment f : d.fragments) {
                    ObjectNode item = docs.addObject();
                    item.put("documentId", d.id); item.put("fragmentId", f.id); item.put("text", f.text);
                }
            }
            user.put("content", JSON.writeValueAsString(payload));
            byte[] request = JSON.writeValueAsBytes(body);
            if (request.length > 8192) throw new IllegalStateException();
            connection = (HttpURLConnection) new URL(target).openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(5000);
            connection.setReadTimeout(10000);
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            connection.setRequestProperty("Authorization", "Bearer " + token);
            connection.setFixedLengthStreamingMode(request.length);
            try (OutputStream output = connection.getOutputStream()) { output.write(request); }
            if (connection.getResponseCode() != 200) throw new IllegalStateException();
            byte[] bytes;
            try (InputStream input = connection.getInputStream(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[4096]; int n; int total = 0;
                while (true) {
                    n = input.read(buffer);
                    if (n == -1) break;
                    total += n;
                    if (total > 32768) throw new IllegalStateException();
                    output.write(buffer, 0, n);
                }
                bytes = output.toByteArray();
            }
            JsonNode root = JSON.readTree(bytes);
            JsonNode content = root.path("choices").path(0).path("message").path("content");
            if (!content.isTextual() || content.textValue().length() > 16000) throw new IllegalStateException();
            JsonNode answer = JSON.readTree(content.textValue());
            JsonNode text = answer.path("answer"), citations = answer.path("citations");
            if (!text.isTextual() || text.textValue().length() > 8000 || !citations.isArray() || citations.size() > 20) throw new IllegalStateException();
            List<GuidelineService.Citation> parsed = new ArrayList<>();
            for (JsonNode c : citations) {
                if (!c.path("documentId").isTextual() || !c.path("fragmentId").isTextual() || !c.path("exactText").isTextual()) throw new IllegalStateException();
                parsed.add(new GuidelineService.Citation(c.path("documentId").textValue(), null, null, c.path("fragmentId").textValue(), c.path("exactText").textValue()));
            }
            return new GuidelineService.Answer(GuidelineService.Status.SUCCESS, text.textValue(), parsed, false);
        } catch (Exception ex) {
            throw new IllegalStateException("Fictional model unavailable");
        } finally {
            if (connection != null) connection.disconnect();
        }
    }
}
