/**
 * 文件说明：MySQL 环境下角色授权、撤销、师生关系、任务作业和跨用户访问限制的集成测试，复用对应业务测试验证数据库兼容性。
 */
package com.kaoyan.ai;

import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

/**
 * 与H2相同的权限及业务流程，在真实MySQL执行，所有业务写入随测试事务回滚。
 * MySQL 环境下角色授权、撤销、师生关系、任务作业和跨用户访问限制的集成测试，复用对应业务测试验证数据库兼容性。
 * <p>测试范围：通过本类用例准备隔离数据并断言相关业务行为；真实数据库或中间件测试按其前置条件运行。</p>
 * <p>主要协作依赖：{@code org.springframework.core.env.Environment environment}。</p>
 */
@EnabledIfSystemProperty(named="mysql.integration",matches="true")
@ActiveProfiles(value="mysql",inheritProfiles=false)
@SpringBootTest(classes=KaoyanAiApplication.class,properties="app.seed-local=false")
class RbacMysqlIntegrationTests extends RbacIntegrationTests {
  @org.springframework.beans.factory.annotation.Autowired org.springframework.core.env.Environment environment;
  /**
   * 确认配置了真实 MySQL 测试环境，不满足条件时跳过相关集成用例。
   */
  @org.junit.jupiter.api.BeforeEach
  void requireRealMysqlConfiguration() { // 确认配置了真实 MySQL 测试环境，不满足条件时跳过相关集成用例。
    org.junit.jupiter.api.Assertions.assertEquals("com.mysql.cj.jdbc.Driver",environment.getProperty("spring.datasource.driver-class-name"));
    org.junit.jupiter.api.Assertions.assertTrue(environment.getProperty("spring.datasource.url","").startsWith("jdbc:mysql:"));
  }
}
