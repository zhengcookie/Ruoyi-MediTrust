package com.ruoyi.framework.web.exception;

import javax.servlet.RequestDispatcher;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.web.servlet.error.ErrorController;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import com.ruoyi.common.core.domain.AjaxResult;
import com.ruoyi.common.utils.StringUtils;

/**
 * 容器 /error 分派兜底。
 *
 * <p>当异常发生在响应已提交之后（例如异步/链路晚到异常触发 ERROR dispatch），
 * 不能再写第二份 JSON body，只记录日志并保留已提交响应。
 */
@RestController
public class GlobalErrorController implements ErrorController
{
    private static final Logger log = LoggerFactory.getLogger(GlobalErrorController.class);

    @RequestMapping("/error")
    public Object error(HttpServletRequest request, HttpServletResponse response)
    {
        Object statusCode = request.getAttribute(RequestDispatcher.ERROR_STATUS_CODE);
        Object message = request.getAttribute(RequestDispatcher.ERROR_MESSAGE);
        Object uri = request.getAttribute(RequestDispatcher.ERROR_REQUEST_URI);
        String requestURI = uri == null ? request.getRequestURI() : String.valueOf(uri);

        if (response != null && response.isCommitted())
        {
            log.error("请求地址'{}',容器错误分派，但响应已提交，忽略二次写入. status={}, message={}",
                    requestURI, statusCode, message);
            return ResponseEntity.status(response.getStatus()).build();
        }

        int code = 500;
        if (statusCode != null)
        {
            try
            {
                code = Integer.parseInt(String.valueOf(statusCode));
            }
            catch (NumberFormatException ignored)
            {
                code = 500;
            }
        }

        String msg = message == null ? "" : String.valueOf(message);
        if (StringUtils.isEmpty(msg) || "No message available".equals(msg))
        {
            msg = code == 404 ? "资源不存在" : "系统异常";
        }

        log.error("请求地址'{}',容器错误分派. status={}, message={}", requestURI, code, msg);
        return AjaxResult.error(code, msg);
    }

}
