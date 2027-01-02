package com.ruoyi.system.guideline;

import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import javax.servlet.FilterChain;
import javax.servlet.ServletException;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Records only request ID, outcome category and latency for the preset QA endpoint.
 * Never logs the request body, query string, evidence, answer, token or exception message.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class GuidelinePresetAuditFilter extends OncePerRequestFilter {
    public static final String REQUEST_ID_HEADER = "X-Request-Id";
    public static final String BUSINESS_STATUS_ATTRIBUTE = GuidelinePresetAuditFilter.class.getName() + ".businessStatus";
    private static final String PRESET_PATH = "/medical/guidelines/qa/preset";
    private static final Logger AUDIT = LoggerFactory.getLogger("guideline.preset.audit");

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (!isPresetRequest(request)) {
            chain.doFilter(request, response);
            return;
        }
        String requestId = UUID.randomUUID().toString().replace("-", "");
        response.setHeader(REQUEST_ID_HEADER, requestId);
        long started = System.nanoTime();
        boolean failed = false;
        try {
            chain.doFilter(request, response);
        } catch (ServletException | IOException | RuntimeException | Error ex) {
            failed = true;
            throw ex;
        } finally {
            String status = failed ? "SERVER_ERROR" : statusCategory(request, response.getStatus());
            long durationMs = (System.nanoTime() - started) / 1_000_000L;
            AUDIT.info("requestId={} status={} durationMs={}", requestId, status, durationMs);
        }
    }

    /** True only for POST /medical/guidelines/qa/preset, including equivalent MVC paths. */
    public static boolean isPresetRequest(HttpServletRequest request) {
        if (!"POST".equalsIgnoreCase(request.getMethod())) return false;
        String uri = request.getRequestURI();
        if (uri == null) return false;
        String contextPath = request.getContextPath();
        if (contextPath != null && !contextPath.isEmpty() && !"/".equals(contextPath)) {
            if (uri.equals(contextPath)) return false;
            if (uri.startsWith(contextPath + "/")) {
                uri = uri.substring(contextPath.length());
            }
        }
        return PRESET_PATH.equals(normalizeMvcPath(uri));
    }

    /** Mirrors Spring MVC matching: decode once, remove matrix parameters, collapse slashes, ignore trailing slash. */
    private static String normalizeMvcPath(String rawPath) {
        String decoded;
        try {
            // URLDecoder would turn a literal '+' into a space; preserve it before decoding percent escapes.
            decoded = URLDecoder.decode(rawPath.replace("+", "%2B"), StandardCharsets.UTF_8.name());
        } catch (Exception ex) {
            return "";
        }
        StringBuilder normalized = new StringBuilder(decoded.length());
        boolean inMatrixParam = false;
        for (int i = 0; i < decoded.length(); i++) {
            char c = decoded.charAt(i);
            if (c == ';') {
                inMatrixParam = true;
                continue;
            }
            if (c == '/') {
                inMatrixParam = false;
                if (normalized.length() == 0 || normalized.charAt(normalized.length() - 1) != '/') {
                    normalized.append('/');
                }
                continue;
            }
            if (!inMatrixParam) normalized.append(c);
        }
        while (normalized.length() > 1 && normalized.charAt(normalized.length() - 1) == '/') {
            normalized.deleteCharAt(normalized.length() - 1);
        }
        return normalized.toString();
    }

    /** Lets exception handlers classify a handled response that keeps HTTP 200 (RuoYi AjaxResult style). */
    public static void markStatus(HttpServletRequest request, String status) {
        if (isPresetRequest(request)) request.setAttribute(BUSINESS_STATUS_ATTRIBUTE, status);
    }

    private static String statusCategory(HttpServletRequest request, int httpStatus) {
        Object businessStatus = request.getAttribute(BUSINESS_STATUS_ATTRIBUTE);
        if (businessStatus instanceof String && !((String) businessStatus).isEmpty()) {
            return (String) businessStatus;
        }
        if (httpStatus >= 200 && httpStatus < 400) return "SUCCESS";
        if (httpStatus >= 400 && httpStatus < 500) return "CLIENT_ERROR";
        if (httpStatus >= 500) return "SERVER_ERROR";
        return "UNKNOWN";
    }
}
