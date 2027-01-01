package com.ruoyi.system.guideline;

import static org.junit.jupiter.api.Assertions.*;
import java.util.Collections;
import org.junit.jupiter.api.Test;

class GuidelinePresetServiceTest {
    @Test void presetCatalogHasFixedImmutableQuestionAndEvidenceSnapshot() {
        GuidelinePresetCase preset = PresetCaseCatalog.find("blue-starflower-basic");
        assertNotNull(preset);
        assertEquals("blue-starflower-basic", preset.caseId);
        assertEquals("蓝星花是什么？", preset.question);
        assertEquals(1, preset.evidence.size());
        GuidelineService.Document doc = preset.evidence.get(0);
        assertEquals("preset-blue-starflower-v1", doc.id);
        assertEquals("虚构蓝星花", doc.title);
        assertEquals("v1", doc.version);
        assertTrue(doc.enabled);
        assertEquals(1, doc.fragments.size());
        assertEquals("paragraph-1", doc.fragments.get(0).id);
        assertEquals("蓝星花是虚构世界中的一种蓝色花朵。", doc.fragments.get(0).text);
        assertThrows(UnsupportedOperationException.class, () -> preset.evidence.clear());
        assertThrows(UnsupportedOperationException.class, () -> doc.fragments.clear());

        assertEquals("blue-starflower-basic", preset.caseId);
        assertNull(PresetCaseCatalog.find("blue-starflower"));
        assertNull(PresetCaseCatalog.find(""));
        assertNull(PresetCaseCatalog.find(null));
    }

    @Test void presetAskUsesSnapshotNotMutableAdminDocuments() {
        GuidelineService service = new GuidelineService();
        service.add("虚构蓝星花", "其他机构", "999", "蓝星花是伪造的管理员导入内容。");
        GuidelineService.Answer answer = service.askPreset("blue-starflower-basic", preset -> {
            assertEquals(1, preset.evidence.size());
            assertEquals("preset-blue-starflower-v1", preset.evidence.get(0).id);
            return new GuidelineService.Answer(GuidelineService.Status.SUCCESS, "蓝星花是虚构花朵。",
                Collections.singletonList(new GuidelineService.Citation("preset-blue-starflower-v1", null, null, "paragraph-1", "蓝星花")), false);
        });
        assertEquals(GuidelineService.Status.SUCCESS, answer.status);
        assertFalse(answer.demo);
        assertTrue(answer.answer.contains("不证明医学充分性"));
        assertTrue(answer.answer.endsWith("蓝星花是虚构花朵。"));
        assertEquals(1, answer.citations.size());
        GuidelineService.Citation c = answer.citations.get(0);
        assertEquals("preset-blue-starflower-v1", c.documentId);
        assertEquals("虚构蓝星花", c.title);
        assertEquals("v1", c.version);
        assertEquals("paragraph-1", c.fragmentId);
        assertEquals("蓝星花", c.exactText);
        assertEquals("蓝星花", c.quote);
    }

    @Test void unknownPresetCaseIsRejectedBeforeAnyModelCall() {
        GuidelineService service = new GuidelineService();
        int[] calls = {0};
        PresetModelClient counting = preset -> { calls[0]++; return null; };
        for (String bad : new String[]{null, "", "unknown-case", "../etc/passwd", "BLUE-STARFLOWER-BASIC"}) {
            assertThrows(IllegalArgumentException.class, () -> service.askPreset(bad, counting));
        }
        assertEquals(0, calls[0]);
    }

    @Test void modelSuppliedWrongTitleOrVersionIsRejectedWhileMatchingIsBackfilled() {
        GuidelineService service = new GuidelineService();
        PresetModelClient wrongTitle = preset -> new GuidelineService.Answer(GuidelineService.Status.SUCCESS, "回答",
            Collections.singletonList(new GuidelineService.Citation("preset-blue-starflower-v1", "伪造标题", null, "paragraph-1", "蓝星花")), false);
        assertEquals(GuidelineService.Status.INVALID_CITATION, service.askPreset("blue-starflower-basic", wrongTitle).status);
        GuidelineService.Answer badTitle = service.askPreset("blue-starflower-basic", wrongTitle);
        assertNull(badTitle.answer);
        assertTrue(badTitle.citations.isEmpty());

        assertEquals(GuidelineService.Status.INVALID_CITATION, service.askPreset("blue-starflower-basic",
            preset -> new GuidelineService.Answer(GuidelineService.Status.SUCCESS, "回答",
                Collections.singletonList(new GuidelineService.Citation("preset-blue-starflower-v1", null, "v999", "paragraph-1", "蓝星花")), false)).status);

        GuidelineService.Answer ok = service.askPreset("blue-starflower-basic",
            preset -> new GuidelineService.Answer(GuidelineService.Status.SUCCESS, "回答",
                Collections.singletonList(new GuidelineService.Citation("preset-blue-starflower-v1", "虚构蓝星花", "v1", "paragraph-1", "蓝星花")), false));
        assertEquals(GuidelineService.Status.SUCCESS, ok.status);
        assertEquals("v1", ok.citations.get(0).version);
    }

    @Test void fabricatedOrMismatchedCitationsAreRejectedAndNeverReturnedAsAnswer() {
        GuidelineService service = new GuidelineService();
        GuidelineService.Citation[] bad = {
            new GuidelineService.Citation("other-doc", null, null, "paragraph-1", "蓝星花"),
            new GuidelineService.Citation("preset-blue-starflower-v1", null, null, "paragraph-99", "蓝星花"),
            new GuidelineService.Citation("preset-blue-starflower-v1", null, null, "paragraph-1", "模型编造的句子"),
            new GuidelineService.Citation("preset-blue-starflower-v1", null, "v2", "paragraph-1", "蓝星花"),
            new GuidelineService.Citation("preset-blue-starflower-v1", "假标题", "v1", "paragraph-1", "蓝星花"),
            new GuidelineService.Citation("preset-blue-starflower-v1", null, null, "paragraph-1", ""),
            new GuidelineService.Citation("preset-blue-starflower-v1", null, null, null, "蓝星花"),
            new GuidelineService.Citation(null, null, null, "paragraph-1", "蓝星花"),
            null
        };
        for (GuidelineService.Citation c : bad) {
            GuidelineService.Answer r = service.askPreset("blue-starflower-basic", preset ->
                new GuidelineService.Answer(GuidelineService.Status.SUCCESS, "假回答", Collections.singletonList(c), false));
            assertEquals(GuidelineService.Status.INVALID_CITATION, r.status, "expected reject for " + (c == null ? "null" : c.documentId + "/" + c.fragmentId + "/" + c.version));
            assertNull(r.answer);
            assertTrue(r.citations.isEmpty());
        }
        // Zero citations or blank answer must not be presented as a verified success.
        for (GuidelineService.Answer raw : new GuidelineService.Answer[]{
            new GuidelineService.Answer(GuidelineService.Status.SUCCESS, "有字无引用", Collections.emptyList(), false),
            new GuidelineService.Answer(GuidelineService.Status.SUCCESS, "   ", Collections.singletonList(new GuidelineService.Citation("preset-blue-starflower-v1", null, null, "paragraph-1", "蓝星花")), false),
            new GuidelineService.Answer(GuidelineService.Status.SUCCESS, "有效答案加坏引用", java.util.Arrays.asList(new GuidelineService.Citation("preset-blue-starflower-v1", null, null, "paragraph-1", "蓝星花"), new GuidelineService.Citation("fake", null, null, "paragraph-1", "蓝星花")), false)
        }) {
            GuidelineService.Answer r = service.askPreset("blue-starflower-basic", preset -> raw);
            assertEquals(GuidelineService.Status.INVALID_CITATION, r.status);
            assertNull(r.answer);
            assertTrue(r.citations.isEmpty());
        }
    }

    @Test void disabledOrFailingClientNeverProducesFakeAnswer() {
        GuidelineService service = new GuidelineService();
        assertEquals(GuidelineService.Status.OUTBOUND_DISABLED, service.askPreset("blue-starflower-basic", null).status);
        assertEquals(GuidelineService.Status.OUTBOUND_DISABLED, service.askPreset("blue-starflower-basic",
            preset -> { throw new PresetOutboundDisabledException("disabled"); }).status);
        GuidelineService.Answer disabled = service.askPreset("blue-starflower-basic",
            preset -> new GuidelineService.Answer(GuidelineService.Status.OUTBOUND_DISABLED, null, Collections.emptyList(), false));
        assertEquals(GuidelineService.Status.OUTBOUND_DISABLED, disabled.status);
        assertNull(disabled.answer);
        assertTrue(disabled.citations.isEmpty());

        GuidelineService.Answer failed = service.askPreset("blue-starflower-basic",
            preset -> { throw new IllegalStateException("upstream timeout"); });
        assertEquals(GuidelineService.Status.MODEL_UNAVAILABLE, failed.status);
        assertNull(failed.answer);
        assertTrue(failed.citations.isEmpty());
    }
}
