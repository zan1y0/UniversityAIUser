/**
 * 文件说明：业务异常类型，携带 HTTP 状态码、业务错误码和可返回客户端的说明，供统一异常处理使用。
 */
package com.kaoyan.ai.common.exception;

/**
 * 业务异常类型，携带 HTTP 状态码、业务错误码和可返回客户端的说明，供统一异常处理使用。
 */
public class ApiException extends RuntimeException {
  private final int status;
  private final String code;

  /**
   * 创建ApiException实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
   *
   * @param status HTTP 状态码或业务状态值，具体类型见签名
   * @param code 业务错误码或待验证编码
   * @param message 对外或日志使用的错误说明
   */
  public ApiException(int status, String code, String message) { // 初始化ApiException，保存依赖或初始数据。
    super(message);
    this.status = status;
    this.code = code;
  }

  /**
   * 返回业务异常对应的 HTTP 状态码，供全局异常处理器设置响应状态。
   *
   * @return 本方法计算、读取或保存后返回的数值；单位和含义见方法说明
   */
  public int status() { // 返回业务异常对应的 HTTP 状态码，供全局异常处理器设置响应状态。
    return status;
  }

  /**
   * 返回可由客户端识别的业务错误码。
   *
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   */
  public String code() { // 返回可由客户端识别的业务错误码。
    return code;
  }

  /**
   * 创建资源不存在异常，用于不存在或不属于当前用户的资源访问。
   *
   * @return 处理得到的 {@code ApiException} 对象，供调用链后续步骤使用
   */
  public static ApiException missing() { // 创建资源不存在异常，用于不存在或不属于当前用户的资源访问。
    return new ApiException(404, "RESOURCE_NOT_FOUND", "资源不存在或不属于当前用户");
  }

  /**
   * 创建当前资源状态不允许执行操作的业务异常。
   *
   * @param message 对外或日志使用的错误说明
   * @return 处理得到的 {@code ApiException} 对象，供调用链后续步骤使用
   */
  public static ApiException state(String message) { // 创建当前资源状态不允许执行操作的业务异常。
    return new ApiException(409, "INVALID_STATE", message);
  }
}
