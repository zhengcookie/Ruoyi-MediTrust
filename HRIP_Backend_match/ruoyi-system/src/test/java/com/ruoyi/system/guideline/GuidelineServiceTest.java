package com.ruoyi.system.guideline;

import static org.junit.jupiter.api.Assertions.*;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class GuidelineServiceTest {
    @Test void modelReceivesOnlyRetrievedParagraphs() {
        GuidelineService s = new GuidelineService();
        GuidelineService.Document original = s.add("title", "source", "1",
            "Fever first match.\n\nSecret unrelated paragraph.\n\nFever second match.");
        AtomicReference<List<GuidelineService.Document>> received = new AtomicReference<>();
        GuidelineService.Answer answer = s.ask("fever", (question, evidence) -> {
            received.set(evidence);
            return new GuidelineService.Answer(GuidelineService.Status.SUCCESS, "answer", Collections.singletonList(
                new GuidelineService.Citation(evidence.get(0).id, "Fever first match.")), false);
        }, false);
        assertEquals(GuidelineService.Status.SUCCESS, answer.status);
        GuidelineService.Document projected = received.get().get(0);
        assertEquals("Fever first match.\n\nFever second match.", projected.content);
        assertEquals(2, projected.fragments.size());
        assertEquals("paragraph-1", projected.fragments.get(0).id);
        assertEquals("paragraph-3", projected.fragments.get(1).id);
        assertEquals("Fever first match.\n\nSecret unrelated paragraph.\n\nFever second match.", original.content);
        assertEquals(original.content, s.list().get(0).content);
    }
    @Test void retrievesFictionalNaturalLanguageOnlyByLiteralCore() {
        GuidelineService s = new GuidelineService();
        GuidelineService.Document d = s.add("虚构资料", "测试", "1", "无关内容。\n\n蓝星综合征的记录仅用于虚构示例。");
        GuidelineService.Answer answer = s.ask("请问蓝星综合征怎么办？", true);
        assertEquals(GuidelineService.Status.SUCCESS, answer.status);
        assertTrue(answer.demo);
        assertTrue(answer.answer.contains("不证明医学充分性"));
        assertEquals(d.id, answer.citations.get(0).documentId);
        assertEquals("paragraph-2", answer.citations.get(0).fragmentId);
        assertEquals("蓝星综合征的记录仅用于虚构示例。", answer.citations.get(0).quote);
        assertEquals(GuidelineService.Status.NO_EVIDENCE, s.ask("请问红星综合征怎么办？", true).status);
        assertEquals(GuidelineService.Status.NO_EVIDENCE, s.ask("请问怎么办？", true).status);
        assertEquals(GuidelineService.Status.INVALID_CITATION, s.ask("请问蓝星综合征怎么办？", (q, e) ->
            new GuidelineService.Answer(GuidelineService.Status.SUCCESS, "answer", Collections.singletonList(
                new GuidelineService.Citation(d.id, "虚构示例")), false), false).status);
        s.disable(d.id);
        assertEquals(GuidelineService.Status.NO_EVIDENCE, s.ask("请问蓝星综合征怎么办？", true).status);
    }
    @Test void evidenceAndModelStates() {
        GuidelineService s = new GuidelineService();
        assertEquals(GuidelineService.Status.NO_EVIDENCE, s.ask("fever", false).status);
        GuidelineService.Document d = s.add("Fever", "Health authority", "2024", "Fever guidance text");
        assertEquals(GuidelineService.Status.MODEL_UNAVAILABLE, s.ask("fever", false).status);
        GuidelineService.Answer demo = s.ask("fever", true);
        assertEquals(GuidelineService.Status.SUCCESS, demo.status);
        assertTrue(demo.demo);
        assertEquals(d.id, demo.citations.get(0).documentId);
        assertTrue(s.disable(d.id));
        assertFalse(s.list().get(0).enabled);
        assertEquals(GuidelineService.Status.NO_EVIDENCE, s.ask("fever", true).status);
        assertFalse(s.disable("missing"));
    }

    @Test void rejectsFabricatedAndUnretrievedCitations() {
        GuidelineService s = new GuidelineService();
        GuidelineService.Document d = s.add("Fever", "source", "1", "Fever guidance");
        GuidelineService.Document other = s.add("Other", "source", "1", "Other text");
        assertEquals(GuidelineService.Status.INVALID_CITATION, s.ask("fever", (q, e) ->
            new GuidelineService.Answer(GuidelineService.Status.SUCCESS, "answer", Collections.singletonList(new GuidelineService.Citation(d.id, "invented")), false), false).status);
        assertEquals(GuidelineService.Status.INVALID_CITATION, s.ask("fever", (q, e) ->
            new GuidelineService.Answer(GuidelineService.Status.SUCCESS, "answer", Collections.singletonList(new GuidelineService.Citation(other.id, "Other text")), false), false).status);
        assertEquals(GuidelineService.Status.SUCCESS, s.ask("fever", (q, e) ->
            new GuidelineService.Answer(GuidelineService.Status.SUCCESS, "answer", Collections.singletonList(new GuidelineService.Citation(d.id, "Fever guidance")), false), false).status);
    }

    @Test void verifiesFragmentMetadataAndRejectsInvalidModelResults() {
        GuidelineService s = new GuidelineService();
        GuidelineService.Document d = s.add("Fever", "source", "2024", "Fever first paragraph\n\nSecond paragraph");
        GuidelineService.Answer answer = s.ask("fever", (q, e) -> new GuidelineService.Answer(
            GuidelineService.Status.SUCCESS, "answer", Collections.singletonList(
                new GuidelineService.Citation(d.id, "Fever", "2024", "paragraph-2", "Second paragraph")), false), false);
        assertEquals(GuidelineService.Status.INVALID_CITATION, answer.status);
        assertEquals(GuidelineService.Status.INVALID_CITATION, s.ask("fever", (q, e) -> new GuidelineService.Answer(
            GuidelineService.Status.SUCCESS, "answer", Collections.singletonList(
                new GuidelineService.Citation(d.id, "Fever", "wrong", "paragraph-2", "Second paragraph")), false), false).status);
        assertEquals(GuidelineService.Status.INVALID_CITATION, s.ask("fever", (q, e) -> new GuidelineService.Answer(
            GuidelineService.Status.SUCCESS, "answer", Collections.emptyList(), false), false).status);
        assertEquals(GuidelineService.Status.INVALID_CITATION, s.ask("fever", (q, e) -> new GuidelineService.Answer(
            null, "answer", Collections.singletonList(new GuidelineService.Citation(d.id, "Fever")), false), false).status);
        assertEquals(GuidelineService.Status.MODEL_UNAVAILABLE, s.ask("fever", (q, e) -> { throw new IllegalStateException(); }, false).status);
        assertEquals(GuidelineService.Status.INVALID_CITATION, s.ask("fever", (q, e) -> {
            s.disable(d.id);
            return new GuidelineService.Answer(GuidelineService.Status.SUCCESS, "answer", Collections.singletonList(new GuidelineService.Citation(d.id, "Fever")), false);
        }, false).status);
    }

    @Test void selectsAndQuotesOnlyMatchingParagraph() {
        GuidelineService s = new GuidelineService();
        s.add("fictional", "example", "1", "Unrelated first paragraph.\n\nBlue flower is made of paper.");
        GuidelineService.Answer answer = s.ask("blue flower", true);
        assertEquals(GuidelineService.Status.SUCCESS, answer.status);
        assertEquals("paragraph-2", answer.citations.get(0).fragmentId);
        assertEquals("Blue flower is made of paper.", answer.citations.get(0).quote);
        assertEquals(GuidelineService.Status.NO_EVIDENCE, s.ask("fictional", true).status);
        assertEquals(GuidelineService.Status.INVALID_CITATION, s.ask("blue flower", (q, e) ->
            new GuidelineService.Answer(GuidelineService.Status.SUCCESS, "answer", Collections.singletonList(
                new GuidelineService.Citation(e.get(0).id, "paper")), false), false).status);
    }

    @Test void disablingAndReenablingEvidenceRejectsInFlightAnswer() {
        GuidelineService service = new GuidelineService();
        GuidelineService.Document document = service.add("Fiction", "Example", "v1", "Blue flower.");
        GuidelineService.Answer answer = service.ask("blue flower", (question, evidence) -> {
            service.disable(document.id);
            service.enable(document.id);
            return new GuidelineService.Answer(GuidelineService.Status.SUCCESS, "answer",
                    Collections.singletonList(new GuidelineService.Citation(document.id, "Blue flower.")), false);
        }, false);
        assertEquals(GuidelineService.Status.INVALID_CITATION, answer.status);
        assertNull(answer.answer);
        assertTrue(answer.citations.isEmpty());
    }

    @Test void unquotedEvidenceBecomingDisabledRejectsInFlightAnswer() {
        GuidelineService service = new GuidelineService();
        GuidelineService.Document first = service.add("First", "Example", "v1", "Blue flower first.");
        GuidelineService.Document second = service.add("Second", "Example", "v1", "Blue flower second.");
        GuidelineService.Answer answer = service.ask("blue flower", (question, evidence) -> {
            assertEquals(2, evidence.size());
            service.disable(second.id);
            return new GuidelineService.Answer(GuidelineService.Status.SUCCESS, "answer",
                    Collections.singletonList(new GuidelineService.Citation(first.id, "Blue flower first.")), false);
        }, false);
        assertEquals(GuidelineService.Status.INVALID_CITATION, answer.status);
        assertNull(answer.answer);
        assertTrue(answer.citations.isEmpty());
    }
}
