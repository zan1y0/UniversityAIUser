/**
 * 文件说明：全局接口异常处理器，将业务异常、校验失败、权限拒绝和请求错误转换为统一 HTTP 响应。
 */
package com.kaoyan.ai.web.advice;

import static com.kaoyan.ai.common.util.Jsons.*;

import com.kaoyan.ai.common.exception.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.*;
import org.springframework.http.*;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

/**
 * 全局接口异常处理器，将业务异常、校验失败、权限拒绝和请求错误转换为统一 HTTP 响应。
 */
@RestControllerAdvice
public class ApiAdvice {
  private static final Logger LOG = LoggerFactory.getLogger(ApiAdvice.class);

  /**
   * 将 ApiException 的状态码和业务错误码转换为统一响应，必要时附带重试相关响应头。
   *
   * @param e 待处理的异常
   * @param r 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @ExceptionHandler(ApiException.class)
  public ResponseEntity<?> business(ApiException e, HttpServletRequest r) { // 将 ApiException 的状态码和业务错误码转换为统一响应，必要时附带重试相关响应头。
    HttpHeaders headers = e.status() == 429 ? retryHeaders() : new HttpHeaders();
    // SSE 客户端只声明接受 text/event-stream；显式指定 JSON 可避免异常响应再触发内容协商失败（429 变 500）。
    headers.setContentType(MediaType.APPLICATION_JSON);
    return ResponseEntity.status(e.status())
        .headers(headers)
        .body(
            obj(
                "code",
                e.code(),
                "message",
                e.getMessage(),
                "data",
                null,
                "traceId",
                r.getAttribute("traceId"),
                "details",
                arr()));
  }

  /**
   * 创建限流等可重试错误使用的响应头，向客户端说明重试间隔。
   *
   * @return 处理得到的 {@code HttpHeaders} 对象，供调用链后续步骤使用
   */
  private HttpHeaders retryHeaders() { // 创建限流等可重试错误使用的响应头，向客户端说明重试间隔。
    HttpHeaders h = new HttpHeaders();
    h.set("Retry-After", "60");
    return h;
  }

  /**
   * 将请求解析、字段约束或参数类型错误转换为客户端可理解的输入错误响应。
   *
   * @param e 待处理的异常
   * @param r 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @ExceptionHandler(MaxUploadSizeExceededException.class)
  public ResponseEntity<?> tooLarge(MaxUploadSizeExceededException e, HttpServletRequest r) {
    // 上传体积超限属于客户端可修正问题，统一返回 413 并保持响应体结构不变。
    LOG.warn("上传内容超过限制 {} {} traceId={}", r.getMethod(), r.getRequestURI(), r.getAttribute("traceId"));
    return business(new ApiException(413, "PAYLOAD_TOO_LARGE", "上传内容超过大小限制"), r);
  }

  @ExceptionHandler({HttpMessageNotReadableException.class,
      org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class,
      org.springframework.web.bind.MissingServletRequestParameterException.class})
  public ResponseEntity<?> invalid(Exception e, HttpServletRequest r) {
    // 将请求解析、字段约束或参数类型错误转换为客户端可理解的输入错误响应。
    // 这类错误发生在控制器方法执行之前，切面拦不到，只能在这里记录。
    // 控制器前 400/404/405 日志
    LOG.warn("请求内容无法解析 {} {} 类型={} traceId={}", r.getMethod(), r.getRequestURI(),
        e.getClass().getSimpleName(), r.getAttribute("traceId"));
    return business(new ApiException(400, "INVALID_REQUEST", "请求内容或文件大小不符合契约"), r);
  }

  /**
   * 将 Spring Security 权限拒绝转换为统一的 403 响应。
   *
   * @param e 待处理的异常
   * @param r 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @ExceptionHandler(org.springframework.security.access.AccessDeniedException.class)
  public ResponseEntity<?> forbidden(Exception e, HttpServletRequest r) { // 将 Spring Security 权限拒绝转换为统一的 403 响应。
    return business(new ApiException(403,"FORBIDDEN","当前角色没有此操作权限"),r);
  }

  /**
   * 路径没有对应处理器时 Spring 会抛 NoResourceFoundException。若不单独处理，会被下面的通用处理器
   * 变成 500，误导成服务故障（例如前端调用了一个当前后端版本还没有的接口）。
   *
   * 将未匹配的资源或接口请求转换为统一的 404 响应。
   *
   * @param e 待处理的异常
   * @param r 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @ExceptionHandler({
    org.springframework.web.servlet.resource.NoResourceFoundException.class,
    org.springframework.web.servlet.NoHandlerFoundException.class
  })//控制器前 400/404/405 日志
  public ResponseEntity<?> missing(Exception e, HttpServletRequest r) { // 路径没有对应处理器时 Spring 会抛 NoResourceFoundException。
    LOG.warn("接口不存在 {} {} traceId={}", r.getMethod(), r.getRequestURI(), r.getAttribute("traceId"));
    return business(
        new ApiException(404, "NOT_FOUND", "请求的接口不存在：" + r.getMethod() + " " + r.getRequestURI()),
        r);
  }

  /**
   * 处理 HTTP 方法不匹配，返回方法不允许错误而非服务器内部错误。
   *
   * @param e 待处理的异常
   * @param r 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @ExceptionHandler(org.springframework.web.HttpRequestMethodNotSupportedException.class)
  public ResponseEntity<?> methodNotAllowed(Exception e, HttpServletRequest r) { // 处理 HTTP 方法不匹配，返回方法不允许错误而非服务器内部错误。
    LOG.warn("接口方法不支持 {} {} traceId={}", r.getMethod(), r.getRequestURI(), r.getAttribute("traceId"));
    return business(
        new ApiException(405, "METHOD_NOT_ALLOWED", "该接口不支持 " + r.getMethod() + " 方法"), r);
  }

  /**
   * 客户端主动断开 SSE/异步流后，容器写回失败会以 AsyncRequestNotUsableException 进入错误派发。
   * 对端已不在，无法再写出响应，这里只记录调试日志，避免被通用处理器当作服务异常刷 ERROR 堆栈和 500。
   *
   * @param e 异步响应写出失败异常（对端已断开）
   */
  @ExceptionHandler(org.springframework.web.context.request.async.AsyncRequestNotUsableException.class)
  public void clientDisconnected(
      org.springframework.web.context.request.async.AsyncRequestNotUsableException e) { // 客户端已断开，无需再写响应。
    LOG.debug("客户端已断开，忽略未完成的异步响应写出: {}", e.getMessage());
  }

  /**
   * 记录未预期异常及请求追踪信息，对外返回统一服务器错误，避免暴露内部堆栈。
   *
   * @param e 待处理的异常
   * @param r 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @ExceptionHandler(Exception.class)
  public ResponseEntity<?> unexpected(Exception e, HttpServletRequest r) { // 记录未预期异常及请求追踪信息，对外返回统一服务器错误，避免暴露内部堆栈。
    LOG.error("请求失败 traceId={}", r.getAttribute("traceId"), e);
    return business(new ApiException(500, "INTERNAL_ERROR", "服务发生异常，请通过 traceId 查询日志"), r);
  }
}
