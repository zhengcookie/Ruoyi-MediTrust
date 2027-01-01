package com.ruoyi.system.guideline;

/** Model gateway for server-owned preset fictional cases. */
public interface PresetModelClient {
    GuidelineService.Answer generate(GuidelinePresetCase presetCase);
}
