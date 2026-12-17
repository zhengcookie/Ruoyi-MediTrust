package com.ruoyi.framework.config;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.web.cors.CorsConfiguration;

class ResourcesConfigCorsTest {

    @Test
    @DisplayName("CORS uses configured origins and never wildcard when credentials are enabled")
    void corsUsesConfiguredOrigins() {
        ResourcesConfig config = new ResourcesConfig();
        config.setAllowedOrigins("http://127.0.0.1:8088,http://localhost:8088,http://localhost:5173");

        CorsConfiguration cors = config.buildCorsConfiguration();

        List<String> patterns = cors.getAllowedOriginPatterns();
        assertNotNull(patterns);
        assertEquals(3, patterns.size());
        assertTrue(patterns.contains("http://127.0.0.1:8088"));
        assertTrue(patterns.contains("http://localhost:8088"));
        assertTrue(patterns.contains("http://localhost:5173"));
        assertFalse(patterns.contains("*"));
        assertEquals(Boolean.TRUE, cors.getAllowCredentials());
        assertTrue(cors.getAllowedHeaders().contains("*"));
        assertTrue(cors.getAllowedMethods().contains("*"));
    }

    @Test
    @DisplayName("CORS trims entries and ignores empty values")
    void corsTrimsEntries() {
        ResourcesConfig config = new ResourcesConfig();
        config.setAllowedOrigins(" https://demo.example.com , ,http://localhost:5173,, ");

        CorsConfiguration cors = config.buildCorsConfiguration();

        List<String> patterns = cors.getAllowedOriginPatterns();
        assertEquals(2, patterns.size());
        assertEquals("https://demo.example.com", patterns.get(0));
        assertEquals("http://localhost:5173", patterns.get(1));
        assertFalse(patterns.contains("*"));
    }
}
