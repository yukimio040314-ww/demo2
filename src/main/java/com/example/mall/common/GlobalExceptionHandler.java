package com.example.mall.common;

import jakarta.validation.ConstraintViolationException;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import java.util.UUID;

@RestControllerAdvice
public class GlobalExceptionHandler {
    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);
    @ExceptionHandler(BusinessException.class)
    public Result<Void> handleBusiness(BusinessException e) { return Result.failure(e.getCode(), e.getMessage()); }
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public Result<Void> handleValidation(MethodArgumentNotValidException e) { return Result.failure(400, e.getBindingResult().getFieldErrors().stream().findFirst().map(x -> x.getDefaultMessage()).orElse("参数校验失败")); }
    @ExceptionHandler(ConstraintViolationException.class)
    public Result<Void> handleConstraint(ConstraintViolationException e) { return Result.failure(400, e.getMessage()); }
    /** 缺少必填查询参数：属于调用方错误，不能落到 500。 */
    @ExceptionHandler(MissingServletRequestParameterException.class)
    public Result<Void> handleMissingParameter(MissingServletRequestParameterException e) { return Result.failure(400, "缺少必填参数：" + e.getParameterName()); }
    /** 参数类型不匹配（如把字符串传给 Long 路径变量）。 */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public Result<Void> handleTypeMismatch(MethodArgumentTypeMismatchException e) { return Result.failure(400, "参数格式不正确：" + e.getName()); }
    /** 请求体缺失或 JSON 不合法。 */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public Result<Void> handleUnreadable(HttpMessageNotReadableException e) { return Result.failure(400, "请求体格式错误"); }
    /** 缺少认证头（登出等接口显式读取 Authorization）。 */
    @ExceptionHandler(MissingRequestHeaderException.class)
    public Result<Void> handleMissingHeader(MissingRequestHeaderException e) { return Result.failure(401, "缺少认证信息"); }
    /** 方法不支持：例如对只支持 POST 的地址接口发 PUT。 */
    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public Result<Void> handleMethodNotSupported(HttpRequestMethodNotSupportedException e) { return Result.failure(405, "请求方法不支持：" + e.getMethod()); }
    /** 未匹配到任何路由，按 404 返回而不是 500。 */
    @ExceptionHandler(NoResourceFoundException.class)
    public Result<Void> handleNoResource(NoResourceFoundException e) { return Result.failure(404, "接口不存在"); }
    @ExceptionHandler(Exception.class)
    public Result<Void> handleOther(Exception e) {
        String traceId = UUID.randomUUID().toString().substring(0, 8);
        log.error("Unhandled request exception, traceId={}", traceId, e);
        return Result.failure(500, "服务器异常，请稍后重试（" + traceId + "）");
    }
}
