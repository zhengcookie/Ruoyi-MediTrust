package com.ruoyi.system.guideline;

import static org.junit.jupiter.api.Assertions.*;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class GuidelinePresetConcurrencyTest {
    private static final String CASE_ID = "blue-starflower-basic";
    private static final String DOC_ID = "preset-blue-starflower-v1";

    private static GuidelineService.Answer okAnswer() {
        return new GuidelineService.Answer(GuidelineService.Status.SUCCESS, "蓝星花是虚构花朵。",
            Collections.singletonList(new GuidelineService.Citation(DOC_ID, "虚构蓝星花", "v1", "paragraph-1", "蓝星花")), false);
    }

    @Test void concurrencyAndQueueAreBoundedAndOverloadRecovers() throws Exception {
        GuidelineService service = new GuidelineService(2, 2, 3000);
        assertEquals(2, service.maxPresetConcurrency());
        assertEquals(2, service.maxPresetQueueSize());
        AtomicInteger inFlight = new AtomicInteger();
        AtomicInteger peakInFlight = new AtomicInteger();
        AtomicInteger enteredModel = new AtomicInteger();
        PresetModelClient slowOk = preset -> {
            enteredModel.incrementAndGet();
            int cur = inFlight.incrementAndGet();
            peakInFlight.accumulateAndGet(cur, Math::max);
            try {
                Thread.sleep(200);
                return okAnswer();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("interrupted");
            } finally {
                inFlight.decrementAndGet();
            }
        };

        int totalCallers = 14;
        CyclicBarrier barrier = new CyclicBarrier(totalCallers);
        ExecutorService callers = Executors.newFixedThreadPool(totalCallers);
        List<Future<GuidelineService.Answer>> futures = new ArrayList<>();
        for (int i = 0; i < totalCallers; i++) {
            futures.add(callers.submit(() -> { barrier.await(2, TimeUnit.SECONDS); return service.askPreset(CASE_ID, slowOk); }));
        }
        int success = 0, overloaded = 0, other = 0;
        for (Future<GuidelineService.Answer> f : futures) {
            GuidelineService.Answer a = f.get(4, TimeUnit.SECONDS);
            if (a.status == GuidelineService.Status.SUCCESS) success++;
            else if (a.status == GuidelineService.Status.OVERLOADED) overloaded++;
            else other++;
            if (a.status != GuidelineService.Status.SUCCESS) assertNull(a.answer);
        }
        callers.shutdownNow();

        assertTrue(peakInFlight.get() <= 2, "concurrent model calls exceeded cap 2: " + peakInFlight.get());
        assertTrue(success > 0, "some callers must complete");
        assertTrue(overloaded > 0, "burst larger than maxConcurrent+maxQueue must shed load with OVERLOADED");
        assertEquals(totalCallers, success + overloaded + other);
        assertTrue(other == 0, "unexpected non-OVERLOADED failures: " + other);
        assertEquals(success + overloaded, totalCallers, "OVERLOADED callers must never have reached model seam");
        assertEquals(success, enteredModel.get(), "rejected OVERLOADED calls must not touch model");
        assertEquals(0, inFlight.get());
        assertEquals(0, service.activePresetModelCalls());
        assertEquals(0, service.queuedPresetModelCalls());

        // Recovered: fresh request succeeds after saturation.
        assertEquals(GuidelineService.Status.SUCCESS, service.askPreset(CASE_ID, slowOk).status);
        assertEquals(0, service.activePresetModelCalls());
    }

    @Test void zeroQueueRejectsWhenAllModelWorkersAreBusy() throws Exception {
        GuidelineService service = new GuidelineService(1, 0, 2000);
        java.util.concurrent.CountDownLatch entered = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        ExecutorService caller = Executors.newSingleThreadExecutor();
        Future<GuidelineService.Answer> active = caller.submit(() -> service.askPreset(CASE_ID, preset -> {
            entered.countDown();
            try { release.await(1, TimeUnit.SECONDS); } catch (InterruptedException ex) { Thread.currentThread().interrupt(); }
            return okAnswer();
        }));
        assertTrue(entered.await(1, TimeUnit.SECONDS));
        try {
            assertEquals(0, service.maxPresetQueueSize());
            assertEquals(GuidelineService.Status.OVERLOADED, service.askPreset(CASE_ID, p -> okAnswer()).status,
                    "zero queue must reject instead of silently accepting one queued task");
            assertEquals(0, service.queuedPresetModelCalls());
        } finally {
            release.countDown();
        }
        assertEquals(GuidelineService.Status.SUCCESS, active.get(1, TimeUnit.SECONDS).status);
        caller.shutdownNow();
    }

    @Test void totalTimeoutCoversQueueWaitAndReleasesWorkersForNextSuccess() throws Exception {
        GuidelineService service = new GuidelineService(1, 2, 250);
        PresetModelClient stalling = preset -> {
            try {
                Thread.sleep(5000);
                return okAnswer();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("interrupted");
            }
        };
        long t0 = System.nanoTime();
        ExecutorService callers = Executors.newFixedThreadPool(3);
        List<Future<GuidelineService.Answer>> fs = new ArrayList<>();
        for (int i = 0; i < 3; i++) fs.add(callers.submit(() -> service.askPreset(CASE_ID, stalling)));
        for (Future<GuidelineService.Answer> f : fs) {
            GuidelineService.Answer a = f.get(3, TimeUnit.SECONDS);
            assertNotEquals(GuidelineService.Status.SUCCESS, a.status);
            assertNull(a.answer);
            assertTrue(a.citations.isEmpty());
        }
        long elapsedMs = (System.nanoTime() - t0) / 1000000L;
        callers.shutdownNow();
        assertTrue(elapsedMs < 1500, "total timeout must bound queue+execution well below 5s stall, took " + elapsedMs + "ms");

        // Worker interrupted by timeout; capacity must return to zero shortly.
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        while ((service.activePresetModelCalls() > 0 || service.queuedPresetModelCalls() > 0) && System.nanoTime() < end) {
            Thread.sleep(20);
        }
        assertEquals(0, service.activePresetModelCalls(), "active model workers not released");
        assertEquals(0, service.queuedPresetModelCalls(), "queued tasks not released");
        assertEquals(GuidelineService.Status.SUCCESS, service.askPreset(CASE_ID, p -> okAnswer()).status);
    }
}
