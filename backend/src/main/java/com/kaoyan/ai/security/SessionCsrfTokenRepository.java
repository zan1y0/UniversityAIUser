/**
 * 文件说明：CSRF 令牌存储适配器，将令牌保存在 HTTP Session 中并使用约定请求头配合安全过滤器校验。
 */
package com.kaoyan.ai.security;

import static com.kaoyan.ai.common.util.Jsons.id;

import jakarta.servlet.http.*;
import org.springframework.security.web.csrf.*;

/**
 * 复用原SESSION内csrf属性及X-CSRF-Token契约，由Spring Security执行校验。
 * CSRF 令牌存储适配器，将令牌保存在 HTTP Session 中并使用约定请求头配合安全过滤器校验。
 */
public class SessionCsrfTokenRepository implements CsrfTokenRepository {
  /**
   * 创建随机 CSRF 令牌，供浏览器后续写请求提交校验。
   *
   * @param r 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 处理得到的 {@code CsrfToken} 对象，供调用链后续步骤使用
   */
  public CsrfToken generateToken(HttpServletRequest r) { // 创建随机 CSRF 令牌，供浏览器后续写请求提交校验。
     return new DefaultCsrfToken("X-CSRF-Token","_csrf",id()+id()); }
  /**
   * 将 CSRF 令牌保存在 HTTP Session 中，令牌为空时清理原值。
   *
   * @param token 访问凭证、随机邀请或锁持有者令牌，按流程使用
   * @param r 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @param w 当前 HTTP 响应，用于写入状态、响应头、Cookie 或正文
   */
  public void saveToken(CsrfToken token,HttpServletRequest r,HttpServletResponse w) { // 将 CSRF 令牌保存在 HTTP Session 中，令牌为空时清理原值。
    if(token==null) { var s=r.getSession(false); if(s!=null)s.removeAttribute("csrf"); }
    else r.getSession(true).setAttribute("csrf",token.getToken());
  }
  /**
   * 从 HTTP Session 恢复现有 CSRF 令牌，未建立时返回空值。
   *
   * @param r 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 处理得到的 {@code CsrfToken} 对象，供调用链后续步骤使用
   */
  public CsrfToken loadToken(HttpServletRequest r) { // 从 HTTP Session 恢复现有 CSRF 令牌，未建立时返回空值。
    var s=r.getSession(false);String value=s==null?null:(String)s.getAttribute("csrf");
    return value==null?null:new DefaultCsrfToken("X-CSRF-Token","_csrf",value);
  }
}
