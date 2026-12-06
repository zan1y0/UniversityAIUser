/**
 * 文件说明：MySQL 环境下邮箱注册、验证码、密码重置、邀请、角色管理和会话撤销的集成测试，复用对应业务测试验证数据库兼容性。
 */
package com.kaoyan.ai;

import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

/**
 * 使用专为本套测试创建的独立 MySQL 实例。
 * MySQL 环境下邮箱注册、验证码、密码重置、邀请、角色管理和会话撤销的集成测试，复用对应业务测试验证数据库兼容性。
 * <p>测试范围：通过本类用例准备隔离数据并断言相关业务行为；真实数据库或中间件测试按其前置条件运行。</p>
 */
@EnabledIfSystemProperty(named="email.mysql.integration",matches="true")
@ActiveProfiles("mysql")
@SpringBootTest(classes=KaoyanAiApplication.class, properties={
    "app.seed-local=false",
    "spring.datasource.url=jdbc:mysql://${MYSQL_HOST}:${MYSQL_PORT}/${MYSQL_DB}?characterEncoding=UTF-8&serverTimezone=UTC&useSSL=false&allowPublicKeyRetrieval=true"})
class EmailSecurityMysqlTests extends EmailSecurityTests {}
