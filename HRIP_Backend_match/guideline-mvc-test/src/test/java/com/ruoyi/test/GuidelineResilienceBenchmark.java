package com.ruoyi.test;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruoyi.system.guideline.FactoryPresetModelClient;
import com.ruoyi.system.guideline.GuidelineService;
import com.ruoyi.system.guideline.PresetModelClient;
import com.sun.net.httpserver.HttpServer;
import java.io.OutputStream;
import java.lang.management.ManagementFactory;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Same-source pre/post benchmark for B (#151): uses only public client/service APIs that exist in both.
 * Manual main(); Surefire ignores it (name ends with Benchmark, not Test). Loopback stub only; no DB/chain/external net.
 */
public final class GuidelineResilienceBenchmark {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String CONTENT = "{\"answer\":\"蓝星花是虚构蓝色花朵。\",\"citations\":[{\"documentId\":\"preset-blue-starflower-v1\",\"fragmentId\":\"paragraph-1\",\"exactText\":\"蓝色花朵\"}]}";
    private static final String ENVELOPE = "{\"choices\":[{\"message\":{\"content\":" + quoteJson(CONTENT) + "}}]}";

    private static String quoteJson(String s) {
        try { return JSON.writeValueAsString(s); } catch (Exception e) { throw new RuntimeException(e); }
    }

    static final class StubState {
        volatile long delayMs = 2;
        final AtomicInteger activeHandlers = new AtomicInteger();
        final AtomicInteger peakInFlight = new AtomicInteger();
        final AtomicInteger totalHits = new AtomicInteger();
        final AtomicInteger clientAborts = new AtomicInteger();
    }

    public static void main(String[] args) throws Exception {
        System.out.println("env.os=" + System.getProperty("os.name") + " " + System.getProperty("os.version"));
        System.out.println("env.java=" + System.getProperty("java.version") + " (" + System.getProperty("java.vendor") + ")");
        System.out.println("env.cores=" + Runtime.getRuntime().availableProcessors());

        StubState stub = new StubState();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        ExecutorService serverPool = Executors.newCachedThreadPool();
        server.setExecutor(serverPool);
        server.createContext("/v1/chat/completions", ex -> {
            int active = stub.activeHandlers.incrementAndGet();
            stub.peakInFlight.accumulateAndGet(active, Math::max);
            stub.totalHits.incrementAndGet();
            try {
                long d = stub.delayMs;
                if (d > 0) Thread.sleep(d);
                byte[] b = ENVELOPE.getBytes(StandardCharsets.UTF_8);
                ex.getResponseHeaders().set("Content-Type", "application/json");
                ex.sendResponseHeaders(200, b.length);
                try (OutputStream os = ex.getResponseBody()) { os.write(b); }
            } catch (Exception e) {
                stub.clientAborts.incrementAndGet();
            } finally {
                stub.activeHandlers.decrementAndGet();
                ex.close();
            }
        });
        server.start();
        String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1/chat/completions";

        // Identical client settings for pre and post: connect timeout 200ms, read timeout 400ms.
        PresetModelClient client = new FactoryPresetModelClient(true, "bench-token", url, 200, 400);
        GuidelineService service = new GuidelineService();

        for (int c : new int[]{1, 4, 8, 16}) {
            stub.delayMs = 2; stub.peakInFlight.set(0); stub.totalHits.set(0);
            runLoad("fast-stub(2ms)", stub, service, client, c, 200, 20);
        }
        for (int c : new int[]{8, 32}) {
            stub.delayMs = 200; stub.peakInFlight.set(0); stub.totalHits.set(0);
            runLoad("slow-stub(200ms)", stub, service, client, c, 192, 0);
        }
        awaitActiveZero(stub, 5000);

        // Stall scenario: stub blocks 4000ms; client configured connect=200/read=400.
        stub.delayMs = 4000; stub.peakInFlight.set(0); stub.totalHits.set(0); stub.clientAborts.set(0);
        int baseThreads = ManagementFactory.getThreadMXBean().getThreadCount();
        long t0 = System.nanoTime();
        ExecutorService callers = Executors.newFixedThreadPool(16);
        List<Future<String>> fs = new ArrayList<>();
        for (int i = 0; i < 16; i++) fs.add(callers.submit(() -> service.askPreset("blue-starflower-basic", client).status.name()));
        int okCount = 0, otherCount = 0;
        for (Future<String> f : fs) { if ("SUCCESS".equals(f.get())) okCount++; else otherCount++; }
        long allDoneMs = (System.nanoTime() - t0) / 1000000L;
        int peakThreadsDuringStall = ManagementFactory.getThreadMXBean().getThreadCount();
        long peakHandlersSeen = stub.peakInFlight.get();

        // Recover stub immediately; test how soon a new call can succeed again.
        stub.delayMs = 2;
        long r0 = System.nanoTime();
        GuidelineService.Status recoverStatus = service.askPreset("blue-starflower-basic", client).status;
        long firstRecoverMs = (System.nanoTime() - r0) / 1000000L;

        long releaseMs = waitRelease(stub, baseThreads, 8000);
        int endThreads = ManagementFactory.getThreadMXBean().getThreadCount();
        System.out.printf("RESULT stall scenario=stall-stub(4000ms) callers=16 clientConnectMs=200 clientReadMs=400 allDone_ms=%d success=%d nonSuccess=%d peakStubInFlight=%d peakJvmThreads=%d baseJvmThreads=%d recoverStatus=%s recoverFirstCall_ms=%d capacityReleased_ms=%d endJvmThreads=%d endStubActive=%d clientAborts=%d%n",
                allDoneMs, okCount, otherCount, peakHandlersSeen, peakThreadsDuringStall, baseThreads, recoverStatus,
                firstRecoverMs, releaseMs, endThreads, stub.activeHandlers.get(), stub.clientAborts.get());
        System.out.printf("RESULT pool-config maxPresetConcurrency=%d maxQueueCapacity=%d totalPresetTimeoutMs=%d activePresetModelCalls=%d queuedPresetModelCalls=%d%n",
                service.maxPresetConcurrency(), service.maxPresetQueueSize(), service.totalPresetTimeoutMillis(),
                service.activePresetModelCalls(), service.queuedPresetModelCalls());

        callers.shutdownNow();
        server.stop(0);
        serverPool.shutdownNow();
    }

    private static void runLoad(String label, StubState stub, GuidelineService service, PresetModelClient client, int concurrency, int n, int warmup) throws Exception {
        stub.peakInFlight.set(0);
        for (int i = 0; i < warmup; i++) service.askPreset("blue-starflower-basic", client);
        stub.peakInFlight.set(0);
        long[] times = new long[n];
        AtomicInteger nonSuccess = new AtomicInteger();
        ExecutorService pool = Executors.newFixedThreadPool(concurrency);
        long s2 = System.nanoTime();
        List<Future<long[]>> tasks = new ArrayList<>();
        for (int t = 0; t < concurrency; t++) {
            tasks.add(pool.submit(() -> {
                long[] local = new long[n / concurrency];
                int fails = 0;
                for (int j = 0; j < local.length; j++) {
                    long s = System.nanoTime();
                    GuidelineService.Status status = service.askPreset("blue-starflower-basic", client).status;
                    local[j] = System.nanoTime() - s;
                    if (status != GuidelineService.Status.SUCCESS) fails++;
                }
                nonSuccess.addAndGet(fails);
                return local;
            }));
        }
        int pos = 0;
        for (Future<long[]> f : tasks) { long[] arr = f.get(); System.arraycopy(arr, 0, times, pos, arr.length); pos += arr.length; }
        long elapsed = System.nanoTime() - s2;
        pool.shutdownNow();
        awaitActiveZero(stub, 3000);
        Arrays.sort(times);
        double mean = 0; for (long v : times) mean += v;
        System.out.printf("RESULT load scenario=%s concurrency=%d n=%d rps=%.1f mean_ms=%.2f p50_ms=%.2f p95_ms=%.2f p99_ms=%.2f max_ms=%.2f peakStubInFlight=%d nonSuccess=%d%n",
                label, concurrency, n, n / (elapsed / 1e9), mean / n / 1e6,
                times[(int)(n * 0.5)] / 1e6, times[(int)(n * 0.95)] / 1e6, times[(int)(n * 0.99)] / 1e6, times[n - 1] / 1e6,
                stub.peakInFlight.get(), nonSuccess.get());
    }

    private static void awaitActiveZero(StubState stub, long maxMs) throws Exception {
        long end = System.nanoTime() + maxMs * 1000000L;
        while (stub.activeHandlers.get() > 0 && System.nanoTime() < end) Thread.sleep(20);
    }

    private static long waitRelease(StubState stub, int baseThreads, long maxMs) throws Exception {
        long start = System.nanoTime();
        long end = start + maxMs * 1000000L;
        while (System.nanoTime() < end) {
            int threads = ManagementFactory.getThreadMXBean().getThreadCount();
            if (stub.activeHandlers.get() == 0 && threads <= baseThreads + 4) {
                return (System.nanoTime() - start) / 1000000L;
            }
            Thread.sleep(25);
        }
        return -1;
    }
}
