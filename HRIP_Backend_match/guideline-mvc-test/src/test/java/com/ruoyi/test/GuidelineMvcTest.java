package com.ruoyi.test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruoyi.common.core.domain.entity.SysRole;
import com.ruoyi.common.core.domain.entity.SysUser;
import com.ruoyi.common.core.domain.model.LoginUser;
import com.ruoyi.system.guideline.GuidelineSecurity;
import com.ruoyi.system.guideline.GuidelineService;
import com.ruoyi.web.controller.system.GuidelineController;
import java.util.Collections;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.mock.web.MockServletContext;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableGlobalMethodSecurity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

class GuidelineMvcTest {
    @Configuration @EnableWebMvc @EnableGlobalMethodSecurity(prePostEnabled = true)
    static class TestContext {
        @Bean GuidelineService guidelineService() { return new GuidelineService(); }
        @Bean GuidelineSecurity guidelineSecurity() { return new GuidelineSecurity((login, key) -> GuidelineSecurity.hasEnabledRole(login.getUser().getRoles(), key)); }
        @Bean GuidelineController guidelineController(GuidelineService service) { return new GuidelineController(service); }
        @Bean Denied denied() { return new Denied(); }
    }
    @RestControllerAdvice static class Denied {
        @ExceptionHandler(AccessDeniedException.class)
        @org.springframework.web.bind.annotation.ResponseStatus(org.springframework.http.HttpStatus.FORBIDDEN)
        void forbidden() { }
    }
    private AnnotationConfigWebApplicationContext context;
    private MockMvc mvc;
    private final ObjectMapper json = new ObjectMapper();

    @BeforeEach void setup() {
        context = new AnnotationConfigWebApplicationContext();
        context.setServletContext(new MockServletContext());
        context.register(TestContext.class);
        context.refresh();
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
    }
    @AfterEach void cleanup() { SecurityContextHolder.clearContext(); context.close(); }

    @Test void authorizationAndEndToEndResponses() throws Exception {
        String qa = "{\"question\":\"diabetes\",\"demo\":true}";
        SecurityContextHolder.getContext().setAuthentication(new AnonymousAuthenticationToken("test", "anonymousUser", Collections.singletonList(new SimpleGrantedAuthority("ROLE_ANONYMOUS"))));
        assertEquals(403, request("/medical/guidelines/qa", qa).getStatus());
        role("patient");
        assertEquals(403, request("/medical/guidelines/qa", qa).getStatus());
        assertEquals(403, request("/medical/guidelines", "{}").getStatus());
        role("doctor");
        assertEquals(403, request("/medical/guidelines", "{}").getStatus());
        assertEquals("NO_EVIDENCE", body(request("/medical/guidelines/qa", qa)).path("data").path("status").asText());
        role("admin");
        String document = "{\"title\":\"Care\",\"source\":\"Hospital\",\"version\":\"v1\",\"content\":\"Monitor diabetes carefully.\"}";
        org.springframework.mock.web.MockHttpServletResponse imported = request("/medical/guidelines", document);
        assertEquals(200, imported.getStatus());
        JsonNode importedData = body(imported).path("data");
        assertEquals("Care", importedData.path("title").asText());
        assertEquals(403, request("/medical/guidelines/qa", qa).getStatus());
        role("doctor");
        JsonNode unavailable = body(request("/medical/guidelines/qa", "{\"question\":\"diabetes\",\"demo\":false}")).path("data");
        assertEquals("MODEL_UNAVAILABLE", unavailable.path("status").asText());
        assertEquals(0, unavailable.path("citations").size());
        JsonNode answer = body(request("/medical/guidelines/qa", qa)).path("data");
        assertEquals("SUCCESS", answer.path("status").asText());
        assertTrue(answer.path("demo").asBoolean());
        assertEquals(1, answer.path("citations").size());
        JsonNode citation = answer.path("citations").get(0);
        assertEquals(importedData.path("id").asText(), citation.path("documentId").asText());
        assertEquals("Care", citation.path("title").asText());
        assertEquals("v1", citation.path("version").asText());
        assertEquals("paragraph-1", citation.path("fragmentId").asText());
        assertEquals("Monitor diabetes carefully.", citation.path("exactText").asText());
    }
    @Test void newVersionReplacesActiveEvidence() throws Exception {
        role("admin");
        JsonNode oldDoc = body(request("/medical/guidelines", "{\"title\":\"Fiction\",\"source\":\"Example\",\"version\":\"v1\",\"content\":\"Blue flower old.\"}")).path("data");
        JsonNode newDoc = body(request("/medical/guidelines", "{\"title\":\"Fiction\",\"source\":\"Example\",\"version\":\"v2\",\"content\":\"Unrelated.\\n\\nBlue flower new.\"}")).path("data");
        JsonNode list = body(mvc.perform(get("/medical/guidelines")).andReturn().getResponse()).path("data");
        assertFalse(list.get(0).path("enabled").asBoolean());
        assertTrue(list.get(1).path("enabled").asBoolean());
        role("doctor");
        JsonNode citation = body(request("/medical/guidelines/qa", "{\"question\":\"blue flower\",\"demo\":true}")).path("data").path("citations").get(0);
        assertNotEquals(oldDoc.path("id").asText(), citation.path("documentId").asText());
        assertEquals(newDoc.path("id").asText(), citation.path("documentId").asText());
        assertEquals("v2", citation.path("version").asText());
        assertEquals("paragraph-2", citation.path("fragmentId").asText());
        assertEquals("Blue flower new.", citation.path("exactText").asText());
        assertEquals(403, request("/medical/guidelines/" + oldDoc.path("id").asText() + "/enable", "{}").getStatus());
        role("admin");
        assertEquals(200, body(request("/medical/guidelines/" + oldDoc.path("id").asText() + "/enable", "{}")).path("code").asInt());
        role("doctor");
        JsonNode restored = body(request("/medical/guidelines/qa", "{\"question\":\"blue flower\",\"demo\":true}")).path("data").path("citations").get(0);
        assertEquals(oldDoc.path("id").asText(), restored.path("documentId").asText());
        assertEquals("v1", restored.path("version").asText());
        role("admin");
        body(request("/medical/guidelines/" + oldDoc.path("id").asText() + "/disable", "{}"));
        role("doctor");
        assertEquals("NO_EVIDENCE", body(request("/medical/guidelines/qa", "{\"question\":\"blue flower\",\"demo\":true}")).path("data").path("status").asText());
    }
    @Test void duplicateImportIsRejectedAndRestartClearsMemory() throws Exception {
        role("admin");
        String document = "{\"title\":\"Fiction\",\"source\":\"Example\",\"version\":\"v1\",\"content\":\"Blue flower.\"}";
        body(request("/medical/guidelines", document));
        JsonNode duplicate = body(request("/medical/guidelines", document));
        assertNotEquals(200, duplicate.path("code").asInt());
        assertEquals(1, body(mvc.perform(get("/medical/guidelines")).andReturn().getResponse()).path("data").size());
        context.close();
        context = new AnnotationConfigWebApplicationContext();
        context.setServletContext(new MockServletContext());
        context.register(TestContext.class);
        context.refresh();
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
        assertEquals(0, body(mvc.perform(get("/medical/guidelines")).andReturn().getResponse()).path("data").size());
        role("doctor");
        assertEquals("NO_EVIDENCE", body(request("/medical/guidelines/qa", "{\"question\":\"blue flower\",\"demo\":true}")).path("data").path("status").asText());
    }
    private org.springframework.mock.web.MockHttpServletResponse request(String path, String content) throws Exception {
        return mvc.perform(post(path).contentType("application/json").content(content)).andReturn().getResponse();
    }
    private JsonNode body(org.springframework.mock.web.MockHttpServletResponse response) throws Exception {
        assertEquals(200, response.getStatus());
        return json.readTree(response.getContentAsString());
    }
    private void role(String key) {
        SysRole role = new SysRole(); role.setRoleKey(key); role.setStatus("0");
        SysUser user = new SysUser(); user.setRoles(Collections.singletonList(role));
        LoginUser login = new LoginUser(user, Collections.emptySet());
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(login, null, Collections.emptyList()));
    }
}
