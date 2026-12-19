/**
 * 文件说明：安全错误响应工具，将认证失败、权限不足等错误写为包含追踪标识的统一 JSON 响应。
 */
package com.kaoyan.ai.security;

import static com.kaoyan.ai.common.util.Jsons.*;

import jakarta.servlet.http.*;
import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 安全错误响应工具，将认证失败、权限不足等错误写为包含追踪标识的统一 JSON 响应。
 */
public final class SecurityErrors {
  private static final Logger LOG = LoggerFactory.getLogger(SecurityErrors.class);
  /**
   * 创建SecurityErrors实例，完成默认初始化；工具类的私有构造用于限制外部实例化。
   */
  private SecurityErrors() { // 限制工具类实例化。
  }
  /**
   * 将错误状态、业务错误码、说明及追踪标识写入 HTTP JSON 响应。
   *
   * @param r 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @param w 当前 HTTP 响应，用于写入状态、响应头、Cookie 或正文
   * @param status HTTP 状态码或业务状态值，具体类型见签名
   * @param code 业务错误码或待验证编码
   * @param message 对外或日志使用的错误说明
   * @throws IOException 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  public static void write(HttpServletRequest r,HttpServletResponse w,int status,String code,String message) throws IOException { // 将错误状态、业务错误码、说明及追踪标识写入 HTTP JSON 响应。
    if(r.getAttribute("traceId")==null)r.setAttribute("traceId",id());
    // 安全层拒绝日志（401/403）
    // 过滤器层的拒绝不会进控制器，切面拦不到，这里补一条日志，401 记 info、403 及以上记 warn。
    String line="安全拒绝 {} {} -> {} {}";
    if(status>=403)LOG.warn(line,r.getMethod(),SessionFilter.path(r),status,code);
    else LOG.info(line,r.getMethod(),SessionFilter.path(r),status,code);
    w.setStatus(status);w.setContentType("application/json;charset=UTF-8");
    w.getWriter().write(obj("code",code,"message",message,"data",null,"traceId",r.getAttribute("traceId"),"details",arr()).toString());
  }
}
