package com.ruoyi.framework.web.exception;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.validation.BindException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingPathVariableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import com.ruoyi.common.constant.HttpStatus;
import com.ruoyi.common.core.domain.AjaxResult;
import com.ruoyi.common.exception.DemoModeException;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.utils.StringUtils;
import com.ruoyi.system.guideline.GuidelinePresetAuditFilter;

/**
 * 全局异常处理器
 * 
 * @author ruoyi
 */
@RestControllerAdvice
public class GlobalExceptionHandler
{
    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    private boolean isCommitted(HttpServletResponse response)
    {
        return response != null && response.isCommitted();
    }

    private Object committedBody(HttpServletRequest request, HttpServletResponse response, String requestURI, Exception e, String scene)
    {
        if (!GuidelinePresetAuditFilter.isPresetRequest(request))
        {
            log.error("请求地址'{}',{}，但响应已提交，忽略二次写入.", requestURI, scene, e);
        }
        return ResponseEntity.status(response.getStatus()).build();
    }

    /**
     * 权限校验异常
     */
    @ExceptionHandler(AccessDeniedException.class)
    public Object handleAccessDeniedException(AccessDeniedException e, HttpServletRequest request, HttpServletResponse response)
    {
        String requestURI = request.getRequestURI();
        GuidelinePresetAuditFilter.markStatus(request, "CLIENT_ERROR");
        if (!GuidelinePresetAuditFilter.isPresetRequest(request))
        {
            log.error("请求地址'{}',权限校验失败'{}'", requestURI, e.getMessage());
        }
        if (isCommitted(response))
        {
            return committedBody(request, response, requestURI, e, "权限校验失败");
        }
        return AjaxResult.error(HttpStatus.FORBIDDEN, "没有权限，请联系管理员授权");
    }

    /**
     * 请求方式不支持
     */
    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public Object handleHttpRequestMethodNotSupported(HttpRequestMethodNotSupportedException e,
            HttpServletRequest request, HttpServletResponse response)
    {
        String requestURI = request.getRequestURI();
        log.error("请求地址'{}',不支持'{}'请求", requestURI, e.getMethod());
        if (isCommitted(response))
        {
            return committedBody(request, response, requestURI, e, "请求方式不支持");
        }
        return AjaxResult.error(e.getMessage());
    }

    /**
     * 业务异常
     */
    @ExceptionHandler(ServiceException.class)
    public Object handleServiceException(ServiceException e, HttpServletRequest request, HttpServletResponse response)
    {
        log.error(e.getMessage(), e);
        if (isCommitted(response))
        {
            return committedBody(request, response, request.getRequestURI(), e, "业务异常");
        }
        Integer code = e.getCode();
        return StringUtils.isNotNull(code) ? AjaxResult.error(code, e.getMessage()) : AjaxResult.error(e.getMessage());
    }

    /**
     * 请求路径中缺少必需的路径变量
     */
    @ExceptionHandler(MissingPathVariableException.class)
    public Object handleMissingPathVariableException(MissingPathVariableException e, HttpServletRequest request, HttpServletResponse response)
    {
        String requestURI = request.getRequestURI();
        log.error("请求路径中缺少必需的路径变量'{}',发生系统异常.", requestURI, e);
        if (isCommitted(response))
        {
            return committedBody(request, response, requestURI, e, "路径变量缺失");
        }
        return AjaxResult.error(String.format("请求路径中缺少必需的路径变量[%s]", e.getVariableName()));
    }

    /**
     * 请求参数类型不匹配
     */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public Object handleMethodArgumentTypeMismatchException(MethodArgumentTypeMismatchException e, HttpServletRequest request, HttpServletResponse response)
    {
        String requestURI = request.getRequestURI();
        log.error("请求参数类型不匹配'{}',发生系统异常.", requestURI, e);
        if (isCommitted(response))
        {
            return committedBody(request, response, requestURI, e, "参数类型不匹配");
        }
        return AjaxResult.error(String.format("请求参数类型不匹配，参数[%s]要求类型为：'%s'，但输入值为：'%s'", e.getName(), e.getRequiredType().getName(), e.getValue()));
    }

    /**
     * 拦截未知的运行时异常
     */
    @ExceptionHandler(RuntimeException.class)
    public Object handleRuntimeException(RuntimeException e, HttpServletRequest request, HttpServletResponse response)
    {
        String requestURI = request.getRequestURI();
        GuidelinePresetAuditFilter.markStatus(request, "SERVER_ERROR");
        if (!GuidelinePresetAuditFilter.isPresetRequest(request))
        {
            log.error("请求地址'{}',发生未知异常.", requestURI, e);
        }
        if (isCommitted(response))
        {
            return committedBody(request, response, requestURI, e, "发生未知异常");
        }
        return AjaxResult.error(GuidelinePresetAuditFilter.isPresetRequest(request) ? "系统繁忙，请稍后重试" : e.getMessage());
    }

    /**
     * 系统异常
     */
    @ExceptionHandler(Exception.class)
    public Object handleException(Exception e, HttpServletRequest request, HttpServletResponse response)
    {
        String requestURI = request.getRequestURI();
        GuidelinePresetAuditFilter.markStatus(request, "SERVER_ERROR");
        if (!GuidelinePresetAuditFilter.isPresetRequest(request))
        {
            log.error("请求地址'{}',发生系统异常.", requestURI, e);
        }
        if (isCommitted(response))
        {
            return committedBody(request, response, requestURI, e, "发生系统异常");
        }
        return AjaxResult.error(GuidelinePresetAuditFilter.isPresetRequest(request) ? "系统繁忙，请稍后重试" : e.getMessage());
    }

    /**
     * 自定义验证异常
     */
    @ExceptionHandler(BindException.class)
    public Object handleBindException(BindException e, HttpServletResponse response)
    {
        log.error(e.getMessage(), e);
        if (isCommitted(response))
        {
            log.error("参数绑定校验异常，但响应已提交，忽略二次写入.", e);
            return ResponseEntity.status(response.getStatus()).build();
        }
        String message = e.getAllErrors().get(0).getDefaultMessage();
        return AjaxResult.error(message);
    }

    /**
     * 自定义验证异常
     */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public Object handleMethodArgumentNotValidException(MethodArgumentNotValidException e, HttpServletResponse response)
    {
        log.error(e.getMessage(), e);
        if (isCommitted(response))
        {
            log.error("参数校验异常，但响应已提交，忽略二次写入.", e);
            return ResponseEntity.status(response.getStatus()).build();
        }
        String message = e.getBindingResult().getFieldError().getDefaultMessage();
        return AjaxResult.error(message);
    }

    /**
     * 演示模式异常
     */
    @ExceptionHandler(DemoModeException.class)
    public Object handleDemoModeException(DemoModeException e, HttpServletResponse response)
    {
        if (isCommitted(response))
        {
            log.error("演示模式异常，但响应已提交，忽略二次写入.", e);
            return ResponseEntity.status(response.getStatus()).build();
        }
        return AjaxResult.error("演示模式，不允许操作");
    }
}
