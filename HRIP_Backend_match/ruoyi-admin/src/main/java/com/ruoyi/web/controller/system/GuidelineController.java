package com.ruoyi.web.controller.system;

import com.fasterxml.jackson.databind.JsonNode;
import com.ruoyi.common.core.domain.AjaxResult;
import com.ruoyi.system.guideline.FactoryPresetModelClient;
import com.ruoyi.system.guideline.GuidelineService;
import com.ruoyi.system.guideline.PresetCaseCatalog;
import com.ruoyi.system.guideline.PresetModelClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/medical/guidelines")
public class GuidelineController {
    private final GuidelineService guidelines;
    private final PresetModelClient presetModelClient;

    @Autowired
    public GuidelineController(GuidelineService guidelines) { this(guidelines, null); }

    public GuidelineController(GuidelineService guidelines, PresetModelClient presetModelClient) {
        this.guidelines = guidelines;
        this.presetModelClient = presetModelClient;
    }

    public static class ImportRequest { public String title, source, version, content; }
    public static class QuestionRequest { public String question; public boolean demo; }

    @PreAuthorize("@guidelineSecurity.hasRole('admin')")
    @PostMapping
    public AjaxResult add(@RequestBody ImportRequest request) {
        return AjaxResult.success(guidelines.add(request.title, request.source, request.version, request.content));
    }

    @PreAuthorize("@guidelineSecurity.hasRole('admin')")
    @GetMapping
    public AjaxResult list() { return AjaxResult.success(guidelines.list()); }

    @PreAuthorize("@guidelineSecurity.hasRole('admin')")
    @PostMapping("/{id}/disable")
    public AjaxResult disable(@PathVariable String id) {
        return guidelines.disable(id) ? AjaxResult.success() : AjaxResult.error("Guideline not found");
    }

    @PreAuthorize("@guidelineSecurity.hasRole('doctor')")
    @PostMapping("/qa")
    public AjaxResult ask(@RequestBody QuestionRequest request) {
        return AjaxResult.success(guidelines.ask(request.question, request.demo));
    }

    @PreAuthorize("@guidelineSecurity.hasRole('doctor')")
    @PostMapping("/qa/preset")
    public AjaxResult askPreset(@RequestBody(required = false) JsonNode body) {
        // Strict whitelist at the boundary: only an object with exactly one textual key "caseId" is allowed.
        if (body == null || !body.isObject() || body.size() != 1 || !body.has("caseId") || !body.get("caseId").isTextual()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "body must be {\"caseId\": \"<preset>\"}");
        }
        String caseId = body.get("caseId").textValue();
        if (PresetCaseCatalog.find(caseId) == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "unknown preset case");
        }
        PresetModelClient client = presetModelClient != null ? presetModelClient : FactoryPresetModelClient.fromEnvironment();
        return AjaxResult.success(guidelines.askPreset(caseId, client));
    }
}
