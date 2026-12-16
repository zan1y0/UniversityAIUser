package com.kaoyan.ai.service.auth;

import com.kaoyan.ai.common.exception.ApiException;

/**
 * EmailVerificationService 的业务服务契约，实现位于 impl 包。
 */
public interface EmailVerificationService {

  public enum Purpose { REGISTER, RESET, ACTIVATE, BIND, CHANGE }

  public static final class InvalidCode extends ApiException {
      /**
       * 创建InvalidCode实例，完成默认初始化；工具类的私有构造用于限制外部实例化。
       */
      public InvalidCode() { // 初始化InvalidCode，保存依赖或初始数据。
         super(422, "INVALID_CODE", "验证码无效、已过期或尝试次数过多"); }
    }

  void reserve(String email, String source);

  void send(Purpose purpose, String email, String scope);

  void reject(Purpose purpose, String email, String scope);

  void consume(Purpose purpose, String email, String scope, String code);

  void cleanup();
}
