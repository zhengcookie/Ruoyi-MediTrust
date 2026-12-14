package com.ruoyi.framework.web.exception;

import com.ruoyi.common.constant.HttpStatus;
import com.ruoyi.common.core.domain.AjaxResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import javax.servlet.RequestDispatcher;
import javax.servlet.http.HttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 回归 #74：响应已提交后发生异常时，不得二次写入 body（避免双 JSON 粘连）。
 */
class GlobalExceptionHandlerTest
{
    private MockMvc mockMvc;
    private GlobalErrorController errorController;

    @BeforeEach
    void setUp()
    {
        errorController = new GlobalErrorController();
        mockMvc = MockMvcBuilders.standaloneSetup(new CommittedResponseController(), errorController)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    @DisplayName("已提交响应后再抛异常：不追加第二份 AjaxResult JSON")
    void postCommitExceptionDoesNotWriteSecondBody() throws Exception
    {
        String body = mockMvc.perform(get("/committed-then-error"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();

        assertEquals("{\"code\":200,\"available\":false,\"evidence\":{},\"operations\":{}}", body);
        assertFalse(body.contains("\"java.io.IOException: The current thread was interrupted\""));
        assertFalse(body.contains("}{"));
    }

    @Test
    @DisplayName("未提交响应时异常仍返回单一 AjaxResult")
    void nonCommittedExceptionReturnsAjaxResult() throws Exception
    {
        String body = mockMvc.perform(get("/normal-error"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();

        assertTrue(body.contains("\"code\":500"));
        assertTrue(body.contains("boom"));
        assertFalse(body.contains("}{"));
    }

    @Test
    @DisplayName("/error 分派且响应已提交：不写第二份 body")
    void errorDispatchAfterCommitDoesNotWriteSecondBody() throws Exception
    {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/error");
        request.setAttribute(RequestDispatcher.ERROR_STATUS_CODE, 500);
        request.setAttribute(RequestDispatcher.ERROR_MESSAGE, "java.io.IOException: The current thread was interrupted");
        request.setAttribute(RequestDispatcher.ERROR_REQUEST_URI, "/admin/evidenceSummary");

        MockHttpServletResponse response = new MockHttpServletResponse();
        response.getWriter().write("{\"code\":200,\"available\":false,\"evidence\":{},\"operations\":{}}");
        response.flushBuffer();
        assertTrue(response.isCommitted());

        Object result = errorController.error(request, response);

        assertEquals("{\"code\":200,\"available\":false,\"evidence\":{},\"operations\":{}}", response.getContentAsString());
        // 不应返回 AjaxResult 错误体；空 ResponseEntity 即可
        assertFalse(result instanceof AjaxResult);
    }

    @Test
    @DisplayName("/error 分派且响应未提交：返回单一 AjaxResult 错误体")
    void errorDispatchBeforeCommitReturnsAjaxResult() throws Exception
    {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/error");
        request.setAttribute(RequestDispatcher.ERROR_STATUS_CODE, 500);
        request.setAttribute(RequestDispatcher.ERROR_MESSAGE, "java.io.IOException: The current thread was interrupted");
        request.setAttribute(RequestDispatcher.ERROR_REQUEST_URI, "/admin/evidenceSummary");

        MockHttpServletResponse response = new MockHttpServletResponse();
        assertFalse(response.isCommitted());

        Object result = errorController.error(request, response);

        assertTrue(result instanceof AjaxResult);
        AjaxResult ajax = (AjaxResult) result;
        assertEquals(500, ajax.get(AjaxResult.CODE_TAG));
        assertEquals("java.io.IOException: The current thread was interrupted", ajax.get(AjaxResult.MSG_TAG));
    }

    @RestController
    static class CommittedResponseController
    {
        @GetMapping("/committed-then-error")
        public void committedThenError(HttpServletResponse response) throws Exception
        {
            response.setContentType("application/json");
            response.setCharacterEncoding("utf-8");
            response.getWriter().write("{\"code\":200,\"available\":false,\"evidence\":{},\"operations\":{}}");
            response.getWriter().flush();
            throw new RuntimeException("java.io.IOException: The current thread was interrupted");
        }

        @GetMapping("/normal-error")
        public void normalError()
        {
            throw new RuntimeException("boom");
        }
    }
}
