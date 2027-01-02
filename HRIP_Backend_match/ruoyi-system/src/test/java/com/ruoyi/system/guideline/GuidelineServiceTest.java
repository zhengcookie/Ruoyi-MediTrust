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
        // Verbatim substrings of retrieved evidence are valid even when they do not repeat the Chinese query.
        assertEquals(GuidelineService.Status.SUCCESS, s.ask("请问蓝星综合征怎么办？", (q, e) ->
            new GuidelineService.Answer(GuidelineService.Status.SUCCESS, "answer", Collections.singletonList(
                new GuidelineService.Citation(d.id, "虚构示例")), false), false).status);
        GuidelineService.Answer fabricated = s.ask("请问蓝星综合征怎么办？", (q, e) ->
            new GuidelineService.Answer(GuidelineService.Status.SUCCESS, "answer", Collections.singletonList(
                new GuidelineService.Citation(d.id, "不存在于原文的内容")), false), false);
        assertEquals(GuidelineService.Status.INVALID_CITATION, fabricated.status);
        assertNull(fabricated.answer);
        assertTrue(fabricated.citations.isEmpty());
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
        assertEquals(GuidelineService.Status.SUCCESS, s.ask("blue flower", (q, e) ->
            new GuidelineService.Answer(GuidelineService.Status.SUCCESS, "answer", Collections.singletonList(
                new GuidelineService.Citation(e.get(0).id, "paper")), false), false).status);
        // Quoting a non-retrieved paragraph of the same document is still rejected.
        assertEquals(GuidelineService.Status.INVALID_CITATION, s.ask("blue flower", (q, e) ->
            new GuidelineService.Answer(GuidelineService.Status.SUCCESS, "answer", Collections.singletonList(
                new GuidelineService.Citation(e.get(0).id, "Unrelated first paragraph.")), false), false).status);
    }

    @Test void bilingualRetrievalAndVerbatimCitationSafety() {
        GuidelineService s = new GuidelineService();
        GuidelineService.Document d = s.add("Intraoperative monitoring guideline", "example", "2024",
            "Intraoperative neurophysiologic monitoring of spinal cord injury in high risk patients.\n\nParking policy for hospital staff vehicles.");
        GuidelineService.Answer demo = s.ask("术中如何监测脊髓损伤？", true);
        assertEquals(GuidelineService.Status.SUCCESS, demo.status);
        assertEquals(d.id, demo.citations.get(0).documentId);
        assertEquals("paragraph-1", demo.citations.get(0).fragmentId);
        assertTrue(demo.citations.get(0).quote.contains("spinal cord injury"));
        assertTrue(demo.citations.get(0).exactText.equals(demo.citations.get(0).quote));

        GuidelineService.Answer crossLanguage = s.ask("术中如何监测脊髓损伤？", (q, e) -> new GuidelineService.Answer(
            GuidelineService.Status.SUCCESS, "监测可降低脊髓损伤风险", Collections.singletonList(
                new GuidelineService.Citation(d.id, "spinal cord injury")), false), false);
        assertEquals(GuidelineService.Status.SUCCESS, crossLanguage.status);
        assertEquals("spinal cord injury", crossLanguage.citations.get(0).quote);

        for (String badQuote : new String[]{"", "   ", "监测可降低脊髓损伤风险（编造）", "Parking policy"}) {
            GuidelineService.Answer bad = s.ask("术中如何监测脊髓损伤？", (q, e) -> new GuidelineService.Answer(
                GuidelineService.Status.SUCCESS, "answer", Collections.singletonList(
                    new GuidelineService.Citation(d.id, badQuote)), false), false);
            assertEquals(GuidelineService.Status.INVALID_CITATION, bad.status, "quote=" + badQuote);
            assertNull(bad.answer);
            assertTrue(bad.citations.isEmpty());
        }
        StringBuilder tooLong = new StringBuilder();
        for (int i = 0; i < 4100; i++) tooLong.append('a');
        assertEquals(GuidelineService.Status.INVALID_CITATION, s.ask("monitoring", (q, e) -> new GuidelineService.Answer(
            GuidelineService.Status.SUCCESS, "answer", Collections.singletonList(
                new GuidelineService.Citation(d.id, tooLong.toString())), false), false).status);
    }

    @Test void outOfScopeInstanceQuestionsAreRefusedWithoutCallingModel() {
        GuidelineService s = new GuidelineService();
        s.add("术中脊髓损伤监测指南", "example", "2024",
            "Intraoperative monitoring reduces spinal cord injury risk. Patients with 95% confidence interval are described.");
        for (String q : new String[]{"张三患者明天手术风险大吗？", "本院采购术中监测设备的价格是多少？", "本项目是否通过医学验收？", "指南结果发送给外部平台是否已审批？"}) {
            GuidelineService.Answer refused = s.ask(q, (question, evidence) -> {
                fail("model must not be called for out-of-scope instance question: " + question);
                return null;
            }, false);
            assertEquals(GuidelineService.Status.NO_EVIDENCE, refused.status, "question=" + q);
            assertNull(refused.answer);
            assertTrue(refused.citations.isEmpty());
        }
        GuidelineService.Answer algorithmGuard = s.ask("本系统的检索准确率是多少？", (question, evidence) -> {
            fail("model must not be called for system accuracy claim: " + question);
            return null;
        }, false);
        assertEquals(GuidelineService.Status.NO_EVIDENCE, algorithmGuard.status);
    }

    @Test void guardrailsDoNotBlanketBlockGeneralPhrases() {
        GuidelineService s = new GuidelineService();
        s.add("综述示例", "example", "2024", "本系统综述 与 systematic review 说明文字。明日复查的文献一般讨论。");
        boolean[] called = {false};
        GuidelineService.Answer answer = s.ask("本系统综述", (q, e) -> {
            called[0] = true;
            return new GuidelineService.Answer(GuidelineService.Status.SUCCESS, "ok", Collections.singletonList(
                new GuidelineService.Citation(e.get(0).id, "本系统综述")), false);
        }, false);
        assertEquals(GuidelineService.Status.SUCCESS, answer.status);
        assertTrue(called[0], "general phrasing '本系统综述' must not be blocked by guardrail");
    }

    @Test void demoModelTruncatesLongParagraphQuoteWithinLimit() {
        GuidelineService s = new GuidelineService();
        StringBuilder paragraph = new StringBuilder();
        for (int i = 0; i < 150; i++) paragraph.append("Intraoperative spinal cord monitoring evidence paragraph sentence. ");
        assertTrue(paragraph.length() > 8000);
        GuidelineService.Document d = s.add("长段落指南", "example", "2024", paragraph.toString());
        GuidelineService.Answer demo = s.ask("spinal cord monitoring", true);
        assertEquals(GuidelineService.Status.SUCCESS, demo.status);
        assertEquals(1, demo.citations.size());
        String quote = demo.citations.get(0).quote;
        assertTrue(quote.length() > 0 && quote.length() <= 4000);
        assertEquals("paragraph-1", demo.citations.get(0).fragmentId);
        assertEquals(d.fragments.get(0).id, demo.citations.get(0).fragmentId);
        assertTrue(d.fragments.get(0).text.startsWith(quote));
        assertTrue(demo.answer.contains(quote));
    }
}
