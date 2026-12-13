/**
 * 文件说明：每个开发演示批次创建独立学生，重复启动保持原学习历史。
 */
package com.kaoyan.ai.infrastructure.bootstrap;

import static com.kaoyan.ai.common.Jsons.*;
import com.kaoyan.ai.persistence.entity.UserAccount;
import com.kaoyan.ai.persistence.repository.UserAccountRepository;
import com.kaoyan.ai.persistence.repository.RecordRepository;
import com.kaoyan.ai.persistence.mapper.IdentityMapper;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** 每个开发演示批次创建独立学生，重复启动保持原学习历史。 */
@Component
@Profile("local")
@ConditionalOnProperty(name = "app.learning.demo-run")
public class LearningDemoAccounts implements ApplicationRunner {
  private final UserAccountRepository accounts;
  private final RecordRepository db;
  private final IdentityMapper identities;
  private final String run;
  private final String password;
  public LearningDemoAccounts(UserAccountRepository accounts, RecordRepository db, IdentityMapper identities,
      @Value("${app.learning.demo-run}") String run, @Value("${app.local-student-password:}") String password) { // 初始化LearningDemoAccounts，保存依赖或初始数据。
    this.accounts = accounts; this.db = db; this.identities = identities; this.run = run; this.password = password;
  }
  @Override
  @Transactional
  public void run(ApplicationArguments args) { // 在启动时准备学习演示账号。
    if (!run.matches("[a-z0-9-]{1,24}") || password.isBlank())
      throw new IllegalArgumentException("开发演示批次需为 1-24 位小写字母数字横线，并设置 LOCAL_STUDENT_PASSWORD");
    for (String student : new String[] {"a", "b"}) {
      String login = "learning-" + student + "-" + run;
      String user = UUID.nameUUIDFromBytes(login.getBytes(StandardCharsets.UTF_8)).toString();
      if (accounts.existsById(user)) continue;
      String display = "推荐演示学生 " + student.toUpperCase();
      accounts.create(new UserAccount(user, login, display, new BCryptPasswordEncoder(12).encode(password)));
      identities.markDevelopmentAccount(user, login + "@example.test");
      db.create("profiles", user, user, obj("user", obj("id", user, "loginName", login, "displayName", display),
          "undergraduateMajor", "尚未填写", "targetProgramId", null, "targetDate", null,
          "dailyMinutes", 120, "timezone", "Asia/Shanghai", "baseline", arr(), "activePlanId", null, "version", 1));
    }
  }
}
