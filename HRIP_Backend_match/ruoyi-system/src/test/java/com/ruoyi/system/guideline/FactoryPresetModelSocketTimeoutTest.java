package com.ruoyi.system.guideline;

import static org.junit.jupiter.api.Assertions.*;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class FactoryPresetModelSocketTimeoutTest {
    private ServerSocket serverSocket;
    private ExecutorService acceptPool;

    @AfterEach void stop() {
        try { if (serverSocket != null) serverSocket.close(); } catch (IOException ignored) { }
        if (acceptPool != null) acceptPool.shutdownNow();
    }

    /**
     * Raw TCP server that holds responses during stall and blocks on socket read afterwards.
     * It only observes client connection closure when the client's underlying TCP socket actually closes (EOF).
     */
    private String startRawFaultServer(boolean[] stallMode, AtomicInteger openSockets, AtomicInteger closedByClient) throws Exception {
        serverSocket = new ServerSocket();
        serverSocket.bind(new java.net.InetSocketAddress("127.0.0.1", 0));
        String url = "http://127.0.0.1:" + serverSocket.getLocalPort() + "/v1/chat/completions";
        acceptPool = Executors.newCachedThreadPool(r -> { Thread t = new Thread(r); t.setDaemon(true); return t; });
        ExecutorService handlers = Executors.newCachedThreadPool(r -> { Thread t = new Thread(r); t.setDaemon(true); return t; });
        acceptPool.submit(() -> {
            while (!serverSocket.isClosed()) {
                try {
                    Socket socket = serverSocket.accept();
                    openSockets.incrementAndGet();
                    handlers.submit(() -> {
                        try (Socket s = socket) {
                            s.setSoTimeout(8000);
                            readHttpRequest(s.getInputStream());
                            if (stallMode[0]) {
                                // Block until client closes TCP socket (EOF or reset).
                                try { s.getInputStream().read(new byte[256]); } catch (IOException ignored) { }
                            } else {
                                String content = "{\"answer\":\"蓝星花是虚构花朵。\",\"citations\":[{\"documentId\":\"preset-blue-starflower-v1\",\"fragmentId\":\"paragraph-1\",\"exactText\":\"蓝星花\"}]}";
                                byte[] body = ("{\"choices\":[{\"message\":{\"content\":" + jsonQuote(content) + "}}]}").getBytes(StandardCharsets.UTF_8);
                                OutputStream out = s.getOutputStream();
                                out.write(("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: " + body.length + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
                                out.write(body);
                                out.flush();
                            }
                        } catch (IOException ignored) {
                        } finally {
                            openSockets.decrementAndGet();
                            closedByClient.incrementAndGet();
                        }
                    });
                } catch (IOException e) { break; }
            }
        });
        return url;
    }

    private static String jsonQuote(String s) {
        try { return new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(s); } catch (Exception e) { return "\"\""; }
    }

    private static void readHttpRequest(InputStream in) throws IOException {
        ByteArrayOutputStream head = new ByteArrayOutputStream();
        int state = 0, b;
        while (head.size() < 16384) {
            b = in.read();
            if (b < 0) throw new IOException("eof before headers");
            head.write(b);
            if ((state == 0 || state == 2) && b == '\r') state++;
            else if ((state == 1 || state == 3) && b == '\n') state++;
            else state = (b == '\r') ? 1 : 0;
            if (state == 4) break;
        }
        String headers = head.toString(StandardCharsets.ISO_8859_1.name());
        int contentLength = 0;
        for (String line : headers.split("\r\n")) {
            if (line.toLowerCase().startsWith("content-length:")) contentLength = Integer.parseInt(line.substring(15).trim());
        }
        int read = 0;
        while (read < contentLength) {
            int n = in.read(new byte[Math.min(4096, contentLength - read)]);
            if (n < 0) break;
            read += n;
        }
    }

    @Test void blockedResponseHeadersAreCutOffByTotalDeadlineAndSocketCloses() throws Exception {
        ServerSocket stalled = new ServerSocket();
        stalled.bind(new java.net.InetSocketAddress("127.0.0.1", 0));
        AtomicInteger closed = new AtomicInteger();
        ExecutorService handler = Executors.newSingleThreadExecutor(r -> { Thread t = new Thread(r); t.setDaemon(true); return t; });
        handler.submit(() -> {
            try (Socket socket = stalled.accept()) {
                readHttpRequest(socket.getInputStream());
                // Keep the connection open without response headers; client getResponseCode() would otherwise rely on readTimeout.
                int value = socket.getInputStream().read();
                if (value < 0) closed.incrementAndGet();
            } catch (IOException ex) { closed.incrementAndGet(); }
        });
        FactoryPresetModelClient client = new FactoryPresetModelClient(true, "tok",
                "http://127.0.0.1:" + stalled.getLocalPort() + "/v1/chat/completions", 1000, 5000, 300);
        long t0 = System.nanoTime();
        GuidelineService.Answer answer = new GuidelineService(1, 1, 1500).askPreset("blue-starflower-basic", client);
        long elapsed = (System.nanoTime() - t0) / 1_000_000L;
        assertEquals(GuidelineService.Status.MODEL_UNAVAILABLE, answer.status);
        assertNull(answer.answer);
        assertTrue(elapsed < 900, "header wait exceeded client total deadline: " + elapsed + "ms");
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(1);
        while (closed.get() == 0 && System.nanoTime() < end) Thread.sleep(10);
        assertTrue(closed.get() > 0, "deadline watchdog must close the underlying TCP socket");
        stalled.close();
        handler.shutdownNow();
    }

    @Test void tricklingBodyBoundedByTotalTimeoutClosesTcpSocketAndRecovers() throws Exception {
        boolean[] stall = {true};
        AtomicInteger openSockets = new AtomicInteger();
        AtomicInteger closed = new AtomicInteger();
        String url = startRawFaultServer(stall, openSockets, closed);

        // Connect timeout 200ms, per-read timeout 1000ms, TOTAL timeout 300ms.
        // A trickling server sending 1 byte per 100ms would keep resetting per-read timeout; total timeout must still cut it.
        FactoryPresetModelClient client = new FactoryPresetModelClient(true, "tok", url, 200, 1000, 300);

        // Custom trickle server for total-timeout proof: sends valid headers + partial body then trickles 1 byte / 80ms.
        String trickleUrl;
        try (ServerSocket ts = new ServerSocket()) {
            ts.bind(new java.net.InetSocketAddress("127.0.0.1", 0));
            trickleUrl = "http://127.0.0.1:" + ts.getLocalPort() + "/v1/chat/completions";
            ExecutorService tricklePool = Executors.newSingleThreadExecutor(r -> { Thread t = new Thread(r); t.setDaemon(true); return t; });
            AtomicInteger trickleClosed = new AtomicInteger();
            tricklePool.submit(() -> {
                try (Socket s = ts.accept()) {
                    readHttpRequest(s.getInputStream());
                    byte[] bytes = "{\"choices\":[{\"message\":{\"content\":\"never-completes-but-keeps-trickling\"}}]}".getBytes(StandardCharsets.UTF_8);
                    s.getOutputStream().write(("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: " + bytes.length + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
                    s.getOutputStream().flush();
                    for (byte value : bytes) {
                        s.getOutputStream().write(value);
                        s.getOutputStream().flush();
                        Thread.sleep(80);
                    }
                } catch (Exception e) { trickleClosed.incrementAndGet(); }
            });
            FactoryPresetModelClient trickleClient = new FactoryPresetModelClient(true, "tok", trickleUrl, 200, 1000, 350);
            long t0 = System.nanoTime();
            GuidelineService.Answer r = new GuidelineService(1, 2, 2000).askPreset("blue-starflower-basic", trickleClient);
            long took = (System.nanoTime() - t0) / 1000000L;
            assertNotEquals(GuidelineService.Status.SUCCESS, r.status);
            assertNull(r.answer);
            assertTrue(took < 900, "total timeout 350ms not enforced against trickling body, took " + took + "ms");
            tricklePool.shutdownNow();
        }

        // Now full-stall fault server through service concurrency/timeout budget.
        GuidelineService service = new GuidelineService(2, 2, 1000);
        ExecutorService callers = Executors.newFixedThreadPool(4);
        java.util.List<java.util.concurrent.Future<GuidelineService.Answer>> fs = new java.util.ArrayList<>();
        for (int i = 0; i < 4; i++) fs.add(callers.submit(() -> service.askPreset("blue-starflower-basic", client)));
        for (java.util.concurrent.Future<GuidelineService.Answer> f : fs) {
            assertEquals(GuidelineService.Status.MODEL_UNAVAILABLE, f.get(3, java.util.concurrent.TimeUnit.SECONDS).status);
        }
        callers.shutdownNow();

        // Underlying TCP connections must actually close (observed by remote peer EOF), and capacity release.
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(3);
        while (openSockets.get() > 0 && System.nanoTime() < deadline) Thread.sleep(25);
        assertEquals(0, openSockets.get(), "upstream TCP sockets still open after timeout");
        assertTrue(closed.get() >= 4);
        deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(2);
        while ((service.activePresetModelCalls() > 0 || service.queuedPresetModelCalls() > 0) && System.nanoTime() < deadline) Thread.sleep(25);
        assertEquals(0, service.activePresetModelCalls());
        assertEquals(0, service.queuedPresetModelCalls());

        // Recovery: fault server switches to healthy responses; same client/service completes QA again.
        stall[0] = false;
        GuidelineService.Answer recovered = service.askPreset("blue-starflower-basic", client);
        assertEquals(GuidelineService.Status.SUCCESS, recovered.status);
        assertEquals("蓝星花", recovered.citations.get(0).quote);
    }
}
