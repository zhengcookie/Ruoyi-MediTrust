package com.ruoyi.web.controller.system;

import com.ruoyi.common.core.domain.AjaxResult;
import com.ruoyi.system.guideline.GuidelineService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/medical/guidelines")
public class GuidelineController {
    private final GuidelineService guidelines;
    public GuidelineController(GuidelineService guidelines) { this.guidelines = guidelines; }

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
}
