package com.ruoyi.system.guideline;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** Fixed server-side catalog of fictional preset cases. Never sourced from caller input. */
public final class PresetCaseCatalog {
    private static final Map<String, GuidelinePresetCase> CASES;

    static {
        Map<String, GuidelinePresetCase> map = new LinkedHashMap<>();
        GuidelineService.Document blueStarflower = new GuidelineService.Document(
                "preset-blue-starflower-v1", "虚构蓝星花", "虚构示例", "v1",
                "蓝星花是虚构世界中的一种蓝色花朵。", true);
        GuidelinePresetCase preset = new GuidelinePresetCase(
                "blue-starflower-basic", "蓝星花是什么？", Collections.singletonList(blueStarflower));
        map.put(preset.caseId, preset);
        CASES = Collections.unmodifiableMap(map);
    }

    private PresetCaseCatalog() { }

    public static GuidelinePresetCase find(String caseId) {
        return caseId == null ? null : CASES.get(caseId);
    }

    /** Used by GuidelineService to seed runtime enabled/version state for preset evidence. */
    public static java.util.List<GuidelinePresetCase> list() {
        return Collections.unmodifiableList(new java.util.ArrayList<>(CASES.values()));
    }
}
