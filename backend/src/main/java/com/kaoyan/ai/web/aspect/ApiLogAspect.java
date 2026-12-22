/**
 * 文件说明：接口层日志切面，为每次控制器调用记录方法、路径、状态、耗时和业务错误码，充当统一访问日志。
 * 接口完成、接口拒绝、接口异常（AOP 切面）
 */
package com.kaoyan.ai.web.aspect;

import com.kaoyan.ai.security.SessionFilter;
import com.kaoyan.ai.common.exception.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * 接口层日志切面，为每次控制器调用记录方法、路径、状态、耗时和业务错误码，充当统一访问日志。
 * <p>职责边界：只观察不干预，原样返回业务结果、原样抛出异常；响应体转换仍由 ApiAdvice 负责。命中切面的是控制器方法，</p>
 * <p>过滤器层的认证拒绝走 SecurityErrors，避免同一请求记两遍。主要协作依赖：{@code SessionFilter#path}；MDC 中的 traceId 由过滤器写入。</p>
 */
@Aspect
@Component
public class ApiLogAspect {
  private static final Logger LOG = LoggerFactory.getLogger(ApiLogAspect.class);
  //logger打日志
  /**
   * 环绕控制器方法，按执行结果记一行访问日志：成功记 info，业务拒绝记 warn 并带错误码，未知异常记 warn 后原样抛出。
   *
   * @param point 当前被拦截的控制器调用
   * @return 控制器原始返回值，不做任何包装
   * @throws Throwable 控制器抛出的原始异常，原样向上传递，由 ApiAdvice 统一转换
   */
  @Around("execution(public * com.kaoyan.ai.controller..*.*(..))")
  public Object log(ProceedingJoinPoint point) throws Throwable { // 环绕控制器方法，记录访问日志与耗时。
    HttpServletRequest request = current();
    long start = System.nanoTime();
    try {
      Object result = point.proceed();
      LOG.info("接口完成 {} {} -> {} 耗时={}ms", method(request), uri(request), status(result), elapsed(start));
      return result;
    } catch (ApiException e) { // 业务拒绝：状态码和错误码都记下来，便于统计 401/403/429 的分布。
      LOG.warn("接口拒绝 {} {} -> {} {} 耗时={}ms 原因={}", method(request), uri(request),
          e.status(), e.code(), elapsed(start), e.getMessage());
      throw e;
    } catch (Throwable e) { // 未知异常：这里只留调用现场，完整堆栈由 ApiAdvice 记录。
      LOG.warn("接口异常 {} {} 耗时={}ms 类型={}", method(request), uri(request),
          elapsed(start), e.getClass().getSimpleName());
      throw e;
    }
  }

  /**
   * 取出当前请求，切面在非 Web 线程（如异步任务）调用时返回空。
   *
   * @return 当前 HTTP 请求，非 Web 线程下为 null
   */
  private static HttpServletRequest current() { // 取出当前请求，非 Web 线程下返回空。
    var attributes = RequestContextHolder.getRequestAttributes();
    return attributes instanceof ServletRequestAttributes servlet ? servlet.getRequest() : null;
  }

  /**
   * 读取请求方法，供日志打印；请求缺失时返回占位符。
   *
   * @param r 当前 HTTP 请求，可能为 null
   * @return HTTP 方法名或占位符
   */
  private static String method(HttpServletRequest r) { // 读取请求方法，请求缺失时返回占位符。
    return r == null ? "-" : r.getMethod();
  }

  /**
   * 读取去掉上下文前缀的请求路径，与 SessionFilter 的公开路径判断保持同一口径。
   *
   * @param r 当前 HTTP 请求，可能为 null
   * @return 请求路径或占位符
   */
  private static String uri(HttpServletRequest r) { // 读取去掉上下文前缀的请求路径。
    return r == null ? "-" : SessionFilter.path(r);
  }

  /**
   * 计算本次调用已消耗的毫秒数。
   *
   * @param start 进入切面时记录的 System.nanoTime 值
   * @return 已消耗的毫秒数
   */
  private static long elapsed(long start) { // 计算本次调用已消耗的毫秒数。
    return (System.nanoTime() - start) / 1_000_000;
  }

  /**
   * 从返回值推断响应状态码，控制器直接返回业务对象时按 200 处理。
   *
   * @param result 控制器返回值
   * @return 响应的 HTTP 状态码
   */
  private static int status(Object result) { // 从返回值推断响应状态码。
    return result instanceof ResponseEntity<?> response ? response.getStatusCode().value() : 200;
  }
}