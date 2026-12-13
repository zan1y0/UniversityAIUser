/**
 * 文件说明：管理员初始化组件，读取引导配置并委托账号生命周期服务执行首次管理员引导流程。
 */
package com.kaoyan.ai.infrastructure.bootstrap;

import com.kaoyan.ai.service.auth.AdminAccounts;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * 管理员初始化组件，读取引导配置并委托账号生命周期服务执行首次管理员引导流程。
 * <p>主要协作依赖：{@code AdminAccounts accounts}。</p>
 */
@Component
public class AdminInitializer implements ApplicationRunner {
  private final AdminAccounts accounts;
  private final String email;
  private final String password;
  private final String name;

  /**
   * 创建AdminInitializer实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
   *
   * @param accounts 账号查询或持久化依赖
   * @param email 待查询、注册、验证或变更的邮箱
   * @param password 待验证或加密的口令，禁止记录原文
   * @param name 当前操作使用的字段名、模型名或展示名称
   */
  AdminInitializer(AdminAccounts accounts, @Value("${BOOTSTRAP_ADMIN_EMAIL:}") String email,
      @Value("${BOOTSTRAP_ADMIN_PASSWORD:}") String password, @Value("${BOOTSTRAP_ADMIN_NAME:管理员}") String name) { // 初始化AdminInitializer，保存依赖或初始数据。
    this.accounts = accounts;
    this.email = email;
    this.password = password;
    this.name = name;
  }

  /**
   * 执行应用启动阶段的初始化或连接探测流程，具体行为由当前组件职责决定。
   *
   * @param args 程序启动参数
   */
  @Override public void run(ApplicationArguments args) { // 执行应用启动阶段的初始化或连接探测流程，具体行为由当前组件职责决定。
    if (email.isBlank() && password.isBlank()) return;
    if (email.isBlank() || password.isBlank()) throw new IllegalStateException("管理员初始化配置不完整");
    accounts.bootstrap(email, password, name);
  }
}
