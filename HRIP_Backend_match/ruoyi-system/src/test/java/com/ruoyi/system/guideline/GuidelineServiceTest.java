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

    @Test void chunksOnlyOnBlankLinesAndNumbersKeptFragmentsContiguously() {
        GuidelineService s = new GuidelineService();
        String content = "  虚构段落甲首行\n虚构段落甲次行  \r\n \t \r\n\n  虚构段落乙   \n\n\n虚构段落丙  ";
        GuidelineService.Document d = s.add("虚构切分", "测试来源", "v1", content);
        assertEquals(content.trim(), d.content);
        assertEquals(3, d.fragments.size());
        assertEquals("paragraph-1", d.fragments.get(0).id);
        assertEquals("虚构段落甲首行\n虚构段落甲次行  ", d.fragments.get(0).text);
        assertEquals("paragraph-2", d.fragments.get(1).id);
        assertEquals("  虚构段落乙   ", d.fragments.get(1).text);
        assertEquals("paragraph-3", d.fragments.get(2).id);
        assertEquals("虚构段落丙", d.fragments.get(2).text);

        GuidelineService.Answer answer = s.ask("虚构段落乙", true);
        assertEquals(GuidelineService.Status.SUCCESS, answer.status);
        assertEquals(1, answer.citations.size());
        assertEquals("paragraph-2", answer.citations.get(0).fragmentId);
        assertEquals("  虚构段落乙   ", answer.citations.get(0).exactText);
        assertEquals(d.id, answer.citations.get(0).documentId);
    }

    @Test void versionSwitchIsScopedToSourceAndTitleGroupAndDuplicateChecksDisabledVersions() {
        GuidelineService s = new GuidelineService();
        GuidelineService.Document a1 = s.add("虚构指南甲", "来源甲", "1.0", "甲组旧版原文");
        GuidelineService.Document b1 = s.add("虚构指南甲", "来源乙", "1.0", "乙组独立原文");
        GuidelineService.Document c1 = s.add("虚构指南乙", "来源甲", "1.0", "第三组独立原文");

        GuidelineService.Document a2 = s.add(" 虚构指南甲 ", "来源甲", "2.0", "甲组新版原文");
        assertEquals(4, s.list().size());
        assertFalse(enabledById(s, a1.id));
        assertTrue(enabledById(s, a2.id));
        assertTrue(enabledById(s, b1.id));
        assertTrue(enabledById(s, c1.id));

        assertTrue(s.enable(a1.id));
        assertTrue(enabledById(s, a1.id));
        assertFalse(enabledById(s, a2.id));
        assertTrue(enabledById(s, b1.id));
        assertTrue(enabledById(s, c1.id));

        assertThrows(IllegalArgumentException.class, () -> s.add("虚构指南甲", "来源甲", "2.0", "重复导入已停用版本"));
        assertThrows(IllegalArgumentException.class, () -> s.add(" 虚构指南甲 ", "来源甲 ", " 1.0 ", "首尾空白归一后仍判重"));
        assertEquals(4, s.list().size());
        assertTrue(enabledById(s, a1.id));
        assertFalse(enabledById(s, a2.id));

        GuidelineService.Document otherCase = s.add("虚构指南甲", "来源甲", "v1", "版本字符串区分大小写");
        assertTrue(enabledById(s, otherCase.id));
        assertFalse(enabledById(s, a1.id));
    }

    @Test void qaRetrievesOnlyEnabledVersionAndCitationPointsToItsExactFragment() {
        GuidelineService s = new GuidelineService();
        GuidelineService.Document v1 = s.add("星芒虚构指南", "虚构机构", "v1",
            "旧版无关段落。\n\n星芒检查应在旧版执行。\n\n星芒剂量为旧版五毫克。");
        GuidelineService.Document v2 = s.add("星芒虚构指南", "虚构机构", "v2",
            "新版首段无关。\n\n新版第二段无关。\n\n星芒检查应在新版执行。\n\n星芒剂量为新版八毫克。");

        assertEquals(GuidelineService.Status.NO_EVIDENCE, s.ask("五毫克", true).status);
        GuidelineService.Answer activeV2 = s.ask("星芒检查", true);
        assertEquals(GuidelineService.Status.SUCCESS, activeV2.status);
        assertEquals(v2.id, activeV2.citations.get(0).documentId);
        assertEquals(v2.title, activeV2.citations.get(0).title);
        assertEquals("v2", activeV2.citations.get(0).version);
        assertEquals("paragraph-3", activeV2.citations.get(0).fragmentId);
        assertEquals("星芒检查应在新版执行。", activeV2.citations.get(0).exactText);
        assertEquals(activeV2.citations.get(0).exactText, activeV2.citations.get(0).quote);

        assertTrue(s.enable(v1.id));
        assertEquals(GuidelineService.Status.NO_EVIDENCE, s.ask("八毫克", true).status);
        GuidelineService.Answer activeV1 = s.ask("星芒检查", true);
        assertEquals(GuidelineService.Status.SUCCESS, activeV1.status);
        assertEquals(v1.id, activeV1.citations.get(0).documentId);
        assertEquals("v1", activeV1.citations.get(0).version);
        assertEquals("paragraph-2", activeV1.citations.get(0).fragmentId);
        assertEquals("星芒检查应在旧版执行。", activeV1.citations.get(0).exactText);
    }

    @Test void importingNewVersionDuringInFlightAskRejectsStaleCitationAndSwitchesFutureAnswers() {
        GuidelineService s = new GuidelineService();
        GuidelineService.Document v1 = s.add("星芒虚构指南", "虚构机构", "v1", "星芒检查应在旧版执行。");
        GuidelineService.Answer stale = s.ask("星芒检查", (question, evidence) -> {
            s.add("星芒虚构指南", "虚构机构", "v2", "星芒检查应在新版执行。");
            return new GuidelineService.Answer(GuidelineService.Status.SUCCESS, "旧版答案",
                Collections.singletonList(new GuidelineService.Citation(v1.id, "星芒检查应在旧版执行。")), false);
        }, false);
        assertEquals(GuidelineService.Status.INVALID_CITATION, stale.status);
        assertNull(stale.answer);
        assertTrue(stale.citations.isEmpty());

        GuidelineService.Answer after = s.ask("星芒检查", true);
        assertEquals(GuidelineService.Status.SUCCESS, after.status);
        assertEquals("v2", after.citations.get(0).version);
    }

    @Test void disabledVersionsStillOccupyCapacityAndFailedImportDoesNotDisableSiblings() {
        GuidelineService s = new GuidelineService();
        GuidelineService.Document base = s.add("组内指南", "来源", "v0", "基线原文");
        for (int i = 1; i < 100; i++) {
            s.add("填充指南" + i, "来源", "v1", "填充内容" + i);
        }
        assertEquals(100, s.list().size());
        assertTrue(s.disable(base.id));
        assertEquals(100, s.list().size());

        IllegalArgumentException capacity = assertThrows(IllegalArgumentException.class,
            () -> s.add("超量指南", "来源", "v1", "超量原文"));
        assertEquals("Guideline collection or field limit exceeded", capacity.getMessage());
        assertEquals(100, s.list().size());
        assertFalse(enabledById(s, base.id));

        assertTrue(s.enable(base.id));
        char[] oversized = new char[100001];
        java.util.Arrays.fill(oversized, '字');
        assertThrows(IllegalArgumentException.class,
            () -> s.add("组内指南", "来源", "v-next", new String(oversized)));
        assertEquals(100, s.list().size());
        assertTrue(enabledById(s, base.id));
        assertEquals(1, s.list().stream().filter(d -> d.title.equals("组内指南") && d.enabled).count());
    }

    private static boolean enabledById(GuidelineService service, String id) {
        return service.list().stream().filter(d -> d.id.equals(id)).findFirst().get().enabled;
    }
}
