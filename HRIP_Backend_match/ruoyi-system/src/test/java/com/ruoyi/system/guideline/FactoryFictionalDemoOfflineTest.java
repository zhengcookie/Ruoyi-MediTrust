package com.ruoyi.system.guideline;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

public final class FactoryFictionalDemoOfflineTest {
    public static void main(String[] args) throws Exception {
        for (int scenario = 0; scenario < 3; scenario++) {
            ProcessBuilder process = new ProcessBuilder(
                    new java.io.File(System.getProperty("java.home"), "bin/java").getPath(),
                    "-cp", System.getProperty("java.class.path"), FactoryFictionalDemo.class.getName());
            process.environment().remove("FACTORY_FICTIONAL_DEMO_ENABLED");
            process.environment().remove("FACTORY_API_KEY");
            if (scenario > 0) process.environment().put("FACTORY_FICTIONAL_DEMO_ENABLED", "true");
            if (scenario == 2) process.environment().put("FACTORY_API_KEY", "invalid token");
            process.redirectErrorStream(true);
            Process child = process.start();
            try (java.io.InputStream output = child.getInputStream()) {
                while (output.read() != -1) { }
            }
            if (child.waitFor() == 0) throw new AssertionError("CLI exit case " + scenario);
        }
        ObjectMapper json = new ObjectMapper();
        AtomicInteger mode = new AtomicInteger();
        AtomicInteger requests = new AtomicInteger();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try {
                requests.incrementAndGet();
                JsonNode request = json.readTree(exchange.getRequestBody());
                if (!"gpt-5.6-luna".equals(request.path("model").asText())) throw new AssertionError();
                JsonNode evidence = json.readTree(request.path("messages").path(1).path("content").asText()).path("evidence").path(0);
                if (!"蓝星花是虚构世界中的一种蓝色花朵。".equals(evidence.path("text").asText()) || evidence.size() != 3) throw new AssertionError();
                if (!"Bearer fictional-test-token".equals(exchange.getRequestHeaders().getFirst("Authorization"))) throw new AssertionError();
                ObjectNode result = json.createObjectNode();
                result.put("answer", "蓝星花是虚构的花朵。");
                ObjectNode citation = result.putArray("citations").addObject();
                citation.put("documentId", evidence.path("documentId").asText());
                citation.put("fragmentId", evidence.path("fragmentId").asText());
                citation.put("exactText", mode.get() == 1 ? "虚构不存在" : evidence.path("text").asText());
                ObjectNode response = json.createObjectNode();
                response.putArray("choices").addObject().putObject("message").put("content", result.toString());
                byte[] bytes = (mode.get() == 3 ? "not-json" : mode.get() == 4 ? new String(new char[33000]).replace('\0', 'x') : response.toString()).getBytes(StandardCharsets.UTF_8);
                int status = mode.get() == 2 ? 302 : mode.get() == 5 ? 500 : 200;
                if (status == 302) exchange.getResponseHeaders().add("Location", "/redirected");
                exchange.sendResponseHeaders(status, bytes.length);
                exchange.getResponseBody().write(bytes);
            } catch (Throwable ex) { failure.set(ex); }
            finally { exchange.close(); }
        });
        server.start();
        try {
            String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/";
            if (FactoryFictionalDemo.execute("false", "fictional-test-token", url) == 0) throw new AssertionError("disabled");
            for (String token : new String[] {null, "", " ", "a b", "a\nb", "é", "a\u007fb"}) {
                if (FactoryFictionalDemo.execute("true", token, url) == 0) throw new AssertionError("invalid token accepted");
            }
            if (requests.get() != 0) throw new AssertionError("invalid configuration sent request");
            mode.set(0);
            if (FactoryFictionalDemo.execute("true", "fictional-test-token", url) != 0) throw new AssertionError("success exit");
            mode.set(5);
            if (FactoryFictionalDemo.execute("true", "fictional-test-token", url) == 0) throw new AssertionError("failure exit");
            GuidelineService.Status[] expected = {GuidelineService.Status.SUCCESS, GuidelineService.Status.INVALID_CITATION, GuidelineService.Status.MODEL_UNAVAILABLE, GuidelineService.Status.MODEL_UNAVAILABLE, GuidelineService.Status.MODEL_UNAVAILABLE, GuidelineService.Status.MODEL_UNAVAILABLE};
            for (int i = 0; i < expected.length; i++) {
                mode.set(i);
                GuidelineService.Answer result = FactoryFictionalDemo.run(url, "fictional-test-token");
                if (result.status != expected[i]) throw new AssertionError("case " + i + ": " + result.status);
                if (failure.get() != null) throw new AssertionError(failure.get());
            }
            if (requests.get() != expected.length + 2) throw new AssertionError("redirect followed");
            slowHeaders();
            System.out.println("Offline fictional model tests passed.");
        } finally { server.stop(0); }
    }

    private static void slowHeaders() throws Exception {
        try (java.net.ServerSocket listener = new java.net.ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1"))) {
            java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
            Thread server = new Thread(() -> {
                try (java.net.Socket socket = listener.accept()) {
                    socket.setSoTimeout(2000);
                    InputStreamReaderRequest.readHeaders(socket.getInputStream());
                    java.io.OutputStream output = socket.getOutputStream();
                    output.write("HTTP/1.1 200 OK\r\nX-Slow: ".getBytes(StandardCharsets.US_ASCII));
                    output.flush();
                    for (int i = 0; i < 30; i++) {
                        Thread.sleep(100);
                        output.write('x');
                        output.flush();
                    }
                } catch (Exception ignored) {
                } finally { done.countDown(); }
            });
            server.setDaemon(true);
            server.start();
            long start = System.nanoTime();
            GuidelineService.Answer answer = FactoryFictionalDemo.run("http://127.0.0.1:" + listener.getLocalPort() + "/", "fictional-test-token", 400);
            long elapsed = java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
            if (answer.status != GuidelineService.Status.MODEL_UNAVAILABLE || elapsed > 2000 || done.getCount() == 0) {
                throw new AssertionError("slow headers did not respect deadline: " + answer.status + " after " + elapsed + "ms");
            }
            listener.close();
        }
    }

    private static final class InputStreamReaderRequest {
        static void readHeaders(java.io.InputStream input) throws java.io.IOException {
            int matched = 0;
            byte[] end = {'\r', '\n', '\r', '\n'};
            while (matched < end.length) {
                int b = input.read();
                if (b == -1) throw new java.io.EOFException();
                matched = b == end[matched] ? matched + 1 : b == end[0] ? 1 : 0;
            }
        }
    }
}
