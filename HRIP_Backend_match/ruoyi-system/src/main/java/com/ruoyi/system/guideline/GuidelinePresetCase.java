package com.ruoyi.system.guideline;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Server-owned immutable fictional case: fixed question and fixed evidence snapshot. */
public final class GuidelinePresetCase {
    public final String id;
    public final String question;
    public final List<GuidelineService.Document> evidence;

    GuidelinePresetCase(String id, String question, List<GuidelineService.Document> evidence) {
        this.id = id;
        this.question = question;
        this.evidence = Collections.unmodifiableList(new ArrayList<>(evidence));
    }
}
