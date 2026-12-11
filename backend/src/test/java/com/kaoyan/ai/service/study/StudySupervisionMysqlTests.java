/**
 * 文件说明：MySQL 环境下学习模式持久化、提醒去重、专注计时及任务完成联动的集成测试，复用对应业务测试验证数据库兼容性。
 */
package com.kaoyan.ai.service.study;

import com.kaoyan.ai.KaoyanAiApplication;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

/**
 * Run against an explicitly supplied, disposable MySQL schema.
 * MySQL 环境下学习模式持久化、提醒去重、专注计时及任务完成联动的集成测试，复用对应业务测试验证数据库兼容性。
 * <p>调用方式：由接口执行器、Controller 或其他业务组件调用；带权限、事务和调度注解的方法以对应注解为执行边界。</p>
 */
@EnabledIfSystemProperty(named = "study.mysql.test", matches = "true")
@ActiveProfiles(value = "mysql", inheritProfiles = false)
@SpringBootTest(classes = KaoyanAiApplication.class, properties = {
    "spring.datasource.url=${STUDY_TEST_MYSQL_URL}",
    "app.seed-local=false"
})
class StudySupervisionMysqlTests extends StudySupervisionTests {}
