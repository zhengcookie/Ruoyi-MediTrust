package com.ruoyi.system.guideline;

import static org.junit.jupiter.api.Assertions.*;
import java.util.Collections;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class GuidelineEvidenceLifecycleTest {
    private static final String CASE_ID = "blue-starflower-basic";
    private static final String PRESET_DOC_ID = "preset-blue-starflower-v1";

    @Test void generalQaCallsModelOutsideLockAndRejectsLateResponseAfterDisable() throws Exception {
        GuidelineService service = new GuidelineService();
        GuidelineService.Document doc = service.add("Fever", "src", "2024", "Fever guidance text");
        CountDownLatch modelEntered = new CountDownLatch(1);
        CountDownLatch releaseModel = new CountDownLatch(1);
        AtomicReference<GuidelineService.Answer> answerRef = new AtomicReference<>();

        Thread caller = new Thread(() -> answerRef.set(service.ask("fever", (question, evidence) -> {
            modelEntered.countDown();
            try { releaseModel.await(3, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            return new GuidelineService.Answer(GuidelineService.Status.SUCCESS, "generated answer",
                Collections.singletonList(new GuidelineService.Citation(evidence.get(0).id, "Fever", "2024", "paragraph-1", "Fever guidance")), false);
        }, false)));
        caller.start();
        assertTrue(modelEntered.await(1, TimeUnit.SECONDS));

        // Admin disable must not block behind an in-flight model network call.
        long t0 = System.nanoTime();
        assertTrue(service.disable(doc.id));
        long disableMs = (System.nanoTime() - t0) / 1000000L;
        releaseModel.countDown();
        caller.join(2000);

        assertTrue(disableMs < 300, "disable blocked behind model call: " + disableMs + "ms");
        assertNotNull(answerRef.get());
        assertNotEquals(GuidelineService.Status.SUCCESS, answerRef.get().status, "disabled doc must not yield SUCCESS after late model return");
        assertNull(answerRef.get().answer);
        assertTrue(answerRef.get().citations.isEmpty());
    }

    @Test void presetEvidenceDisabledBeforeCallMakesZeroModelRequestsAndReturnsNoAnswer() {
        GuidelineService service = new GuidelineService();
        assertTrue(service.disablePresetEvidence(PRESET_DOC_ID));
        assertFalse(service.disablePresetEvidence("missing-preset-doc"));
        assertEquals(false, service.listPresetEvidence().get(0).enabled);

        AtomicInteger modelCalls = new AtomicInteger();
        PresetModelClient counting = preset -> {
            modelCalls.incrementAndGet();
            return new GuidelineService.Answer(GuidelineService.Status.SUCCESS, "不应返回",
                Collections.singletonList(new GuidelineService.Citation(PRESET_DOC_ID, null, null, "paragraph-1", "蓝星花")), false);
        };
        GuidelineService.Answer answer = service.askPreset(CASE_ID, counting);
        assertNotEquals(GuidelineService.Status.SUCCESS, answer.status);
        assertNull(answer.answer);
        assertTrue(answer.citations.isEmpty());
        assertEquals(0, modelCalls.get(), "disabled preset evidence must short-circuit before model call");
    }

    @Test void presetEvidenceDisabledMidFlightRejectsLateModelResponse() throws Exception {
        GuidelineService service = new GuidelineService();
        CountDownLatch modelEntered = new CountDownLatch(1);
        CountDownLatch releaseModel = new CountDownLatch(1);
        AtomicReference<GuidelineService.Answer> answerRef = new AtomicReference<>();

        PresetModelClient slowClient = preset -> {
            modelEntered.countDown();
            try { releaseModel.await(3, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            return new GuidelineService.Answer(GuidelineService.Status.SUCCESS, "迟到生成的答案",
                Collections.singletonList(new GuidelineService.Citation(PRESET_DOC_ID, "虚构蓝星花", "v1", "paragraph-1", "蓝星花")), false);
        };

        Thread caller = new Thread(() -> answerRef.set(service.askPreset(CASE_ID, slowClient)));
        caller.start();
        assertTrue(modelEntered.await(1, TimeUnit.SECONDS));

        long t0 = System.nanoTime();
        assertTrue(service.disablePresetEvidence(PRESET_DOC_ID));
        long disableMs = (System.nanoTime() - t0) / 1000000L;
        releaseModel.countDown();
        caller.join(2000);

        assertTrue(disableMs < 300, "preset disable blocked behind model call: " + disableMs + "ms");
        assertNotNull(answerRef.get());
        assertNotEquals(GuidelineService.Status.SUCCESS, answerRef.get().status);
        assertNull(answerRef.get().answer);
        assertTrue(answerRef.get().citations.isEmpty());
    }
}
