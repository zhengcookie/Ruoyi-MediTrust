package com.ruoyi.web.controller.system;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruoyi.common.core.domain.AjaxResult;
import com.ruoyi.system.guideline.FactoryPresetModelClient;
import com.ruoyi.system.guideline.GuidelinePresetAuditFilter;
import com.ruoyi.system.guideline.GuidelineService;
import com.ruoyi.system.guideline.PresetCaseCatalog;
import com.ruoyi.system.guideline.PresetModelClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import javax.servlet.http.HttpServletRequest;

@RestController
@RequestMapping("/medical/guidelines")
public class GuidelineController {
    private static final ObjectMapper PRESET_JSON = new ObjectMapper();
    private final GuidelineService guidelines;
    private final PresetModelClient presetModelClient;

    @Autowired
    public GuidelineController(GuidelineService guidelines) {
        this(guidelines, FactoryPresetModelClient.fromEnvironment());
    }

    public GuidelineController(GuidelineService guidelines, PresetModelClient presetModelClient) {
        this.guidelines = guidelines;
        this.presetModelClient = presetModelClient;
    }

    public static class ImportRequest { public String title, source, version, content; }
    public static class QuestionRequest { public String question; public boolean demo; }

    @PreAuthorize("@guidelineSecurity.hasRole('admin')")
    @PostMapping
    public AjaxResult add(@RequestBody ImportRequest request) {
        try {
            // Managed guidelines are accepted as JSON text only; TXT/DOCX/PDF binary parsing is unsupported.
            return AjaxResult.success(guidelines.add(request == null ? null : request.title,
                request == null ? null : request.source, request == null ? null : request.version,
                request == null ? null : request.content));
        } catch (IllegalArgumentException ex) {
            return AjaxResult.error(ex.getMessage());
        }
    }

    @PreAuthorize("@guidelineSecurity.hasRole('admin')")
    @GetMapping
    public AjaxResult list() { return AjaxResult.success(guidelines.list()); }

    @PreAuthorize("@guidelineSecurity.hasRole('admin')")
    @PostMapping("/{id}/disable")
    public AjaxResult disable(@PathVariable String id) {
        return guidelines.disable(id) ? AjaxResult.success() : AjaxResult.error("Guideline not found");
    }

    @PreAuthorize("@guidelineSecurity.hasRole('admin')")
    @PostMapping("/{id}/enable")
    public AjaxResult enable(@PathVariable String id) {
        return guidelines.enable(id) ? AjaxResult.success() : AjaxResult.error("Guideline not found");
    }

    @PreAuthorize("@guidelineSecurity.hasRole('doctor')")
    @PostMapping("/qa")
    public AjaxResult ask(@RequestBody QuestionRequest request) {
        try {
            return AjaxResult.success(guidelines.ask(request == null ? null : request.question, request != null && request.demo));
        } catch (IllegalArgumentException ex) {
            // Keep invalid questions on the same business-error body contract as import instead of an uncaught exception.
            return AjaxResult.error(ex.getMessage());
        }
    }

    @PreAuthorize("@guidelineSecurity.hasRole('doctor')")
    @PostMapping("/qa/preset")
    public ResponseEntity<AjaxResult> askPreset(@RequestBody(required = false) String rawBody, HttpServletRequest request) {
        // Parse inside the controller and return 400 directly: RuoYi GlobalExceptionHandler otherwise
        // maps HttpMessageNotReadableException / ResponseStatusException (RuntimeException) to HTTP 200 code=500.
        if (rawBody == null || rawBody.length() > 8192) return presetBadRequest("preset body required and must be <= 8192 chars");
        JsonNode body;
        try {
            body = PRESET_JSON.readTree(rawBody);
        } catch (Exception ex) {
            return presetBadRequest("preset body must be valid JSON");
        }
        // Strict whitelist: only a JSON object with exactly one textual key "caseId".
        JsonNode caseIdNode = body != null && body.isObject() && body.size() == 1 ? body.get("caseId") : null;
        if (caseIdNode == null || !caseIdNode.isTextual()) {
            return presetBadRequest("body must be {\"caseId\": \"<preset>\"}");
        }
        String caseId = caseIdNode.textValue();
        if (!caseId.matches("[a-z0-9][a-z0-9-]{0,63}") || PresetCaseCatalog.find(caseId) == null) {
            return presetBadRequest("unknown preset case");
        }
        GuidelineService.Answer answer = guidelines.askPreset(caseId, presetModelClient);
        request.setAttribute(GuidelinePresetAuditFilter.BUSINESS_STATUS_ATTRIBUTE, answer.status.name());
        return ResponseEntity.ok(AjaxResult.success(answer));
    }

    private static ResponseEntity<AjaxResult> presetBadRequest(String message) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(AjaxResult.error(HttpStatus.BAD_REQUEST.value(), message));
    }
}
