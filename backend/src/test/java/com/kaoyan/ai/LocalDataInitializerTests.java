/**
 * 文件说明：本地种子初始化开关、密码必填及已有账号保留的测试，验证正常流程、关键边界及回归行为。
 */
package com.kaoyan.ai;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.kaoyan.ai.infrastructure.bootstrap.LocalDataInitializer;
import com.kaoyan.ai.persistence.repository.RecordRepository;
import com.kaoyan.ai.persistence.repository.UserAccountRepository;
import org.junit.jupiter.api.Test;

/**
 * 本地种子初始化开关、密码必填及已有账号保留的测试，验证正常流程、关键边界及回归行为。
 * <p>测试范围：通过本类用例准备隔离数据并断言相关业务行为；真实数据库或中间件测试按其前置条件运行。</p>
 */
class LocalDataInitializerTests {
  /**
   * 验证缺少本地密码时在创建示例账号前停止。
   */
  @Test
  void missingOrBlankPasswordStopsBeforeCreatingAccounts() { // 验证缺少本地密码时在创建示例账号前停止。
    for (String password : new String[] {"", "  \t"}) {
      var records = mock(RecordRepository.class);
      var accounts = mock(UserAccountRepository.class);
      var initializer = new LocalDataInitializer(records, true, password, accounts, org.mockito.Mockito.mock(com.kaoyan.ai.persistence.mapper.IdentityMapper.class));

      var error = assertThrows(IllegalStateException.class, () -> initializer.run(null));

      assertTrue(error.getMessage().contains("LOCAL_STUDENT_PASSWORD"));
      verify(accounts, never()).create(any());
      verifyNoInteractions(records);
    }
  }

  /**
   * 验证已存在账号不会要求重新配置或覆盖原密码。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Test
  void existingAccountDoesNotRequireOrOverwritePassword() throws Exception { // 验证已存在账号不会要求重新配置或覆盖原密码。
    var records = mock(RecordRepository.class);
    var accounts = mock(UserAccountRepository.class);
    when(accounts.existsById(LocalDataInitializer.USER)).thenReturn(true);

    new LocalDataInitializer(records, true, "", accounts, org.mockito.Mockito.mock(com.kaoyan.ai.persistence.mapper.IdentityMapper.class)).run(null);

    verify(accounts, never()).create(any());
    verifyNoInteractions(records);
  }

  /**
   * 验证关闭种子初始化时不要求配置本地账号密码。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Test
  void disabledSeedingDoesNotRequirePassword() throws Exception { // 验证关闭种子初始化时不要求配置本地账号密码。
    var records = mock(RecordRepository.class);
    var accounts = mock(UserAccountRepository.class);

    new LocalDataInitializer(records, false, "", accounts, org.mockito.Mockito.mock(com.kaoyan.ai.persistence.mapper.IdentityMapper.class)).run(null);

    verifyNoInteractions(records, accounts, org.mockito.Mockito.mock(com.kaoyan.ai.persistence.mapper.IdentityMapper.class));
  }
}
