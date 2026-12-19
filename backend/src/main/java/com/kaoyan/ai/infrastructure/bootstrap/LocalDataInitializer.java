/**
 * 文件说明：本地开发种子数据初始化器，按开关准备演示账号及学习数据，校验本地密码配置。
 */
package com.kaoyan.ai.infrastructure.bootstrap;

import static com.kaoyan.ai.common.util.Jsons.*;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.kaoyan.ai.model.auth.data.UserAccount;
import com.kaoyan.ai.repository.record.RecordRepository;
import com.kaoyan.ai.repository.auth.UserAccountRepository;
import java.nio.file.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 明确标注为本地联调样例，不伪造真实院校招生信息或历年真题。
 * 本地开发种子数据初始化器，按开关准备演示账号及学习数据，校验本地密码配置。
 * <p>主要协作依赖：{@code RecordRepository db}；{@code UserAccountRepository accounts}；{@code com.kaoyan.ai.mapper.auth.IdentityMapper identities}。</p>
 */
@Component
@Order(100)
public class LocalDataInitializer implements ApplicationRunner {
  public static final String USER = "10000000-0000-4000-8000-000000000001";
  public static final String SECOND = "10000000-0000-4000-8000-000000000002";
  public static final String PROGRAM = "20000000-0000-4000-8000-000000000001";
  public static final String PROGRAM2 = "20000000-0000-4000-8000-000000000002";
  public static final String MATH = "30000000-0000-4000-8000-000000000001";
  public static final String ENGLISH = "30000000-0000-4000-8000-000000000002";
  public static final String POLITICS = "30000000-0000-4000-8000-000000000003";
  public static final String PROFESSIONAL = "30000000-0000-4000-8000-000000000004";
  private final RecordRepository db;
  private final boolean seed;
  private final String studentPassword;
  private final UserAccountRepository accounts;
  private final com.kaoyan.ai.mapper.auth.IdentityMapper identities;

  /**
   * 创建LocalDataInitializer实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
   *
   * @param db 业务持久化访问组件
   * @param seed 是否启用本地示例数据初始化
   * @param studentPassword 本地学生示例账号初始口令
   * @param accounts 账号查询或持久化依赖
   * @param identities 邮箱身份持久化依赖
   */
  public LocalDataInitializer(
      RecordRepository db,
      @Value("${app.seed-local:false}") boolean seed,
      @Value("${app.local-student-password:}") String studentPassword,
      UserAccountRepository accounts, com.kaoyan.ai.mapper.auth.IdentityMapper identities) { // 初始化LocalDataInitializer，保存依赖或初始数据。
    this.db = db;
    this.seed = seed;
    this.studentPassword = studentPassword;
    this.accounts = accounts;
    this.identities = identities;
  }

  /**
   * 执行应用启动阶段的初始化或连接探测流程，具体行为由当前组件职责决定。
   * <p>事务边界：在 Spring 管理的事务中执行，具体回滚规则以注解和异常类型为准。</p>
   *
   * @param args 程序启动参数
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Override
  @Transactional
  public void run(ApplicationArguments args) throws Exception { // 执行应用启动阶段的初始化或连接探测流程，具体行为由当前组件职责决定。
    if (!seed) return;
    if (accounts.existsById(USER)) return;
    if (studentPassword.isBlank()) {
      throw new IllegalStateException(
          "首次初始化本地演示账号必须设置 LOCAL_STUDENT_PASSWORD 或 app.local-student-password");
    }
    account(USER, "student", "本地联调同学");
    account(SECOND, "student2", "第二位本地联调同学");
    for (String program : List.of(PROGRAM, PROGRAM2)) {
      ObjectNode p =
          obj(
              "id",
              program,
              "schoolName",
              "本地联调示例院校 " + (program.equals(PROGRAM) ? "A" : "B"),
              "programName",
              "计算机技术（联调样例）",
              "major",
              "计算机",
              "region",
              "北京",
              "year",
              2027,
              "difficulty",
              "medium",
              "scoreLine",
              null,
              "enrollment",
              null,
              "admissionRatio",
              null,
              "sources",
              arr(),
              "snapshotId",
              id());
      db.create("programs", program, "public", p);
    }
    String[] subjects = {MATH, ENGLISH, POLITICS, PROFESSIONAL},
        categories = {"math", "english", "politics", "professional"},
        names = {"导数与极限", "英语词汇", "政治理论基础", "数据结构"};
    for (int i = 0; i < subjects.length; i++) {
      String sid = subjects[i], kid = String.format("40000000-0000-4000-8000-%012d", i + 1);
      String powerFunction = "40000000-0000-4000-8000-000000000005";
      ObjectNode tree =
          obj(
              "subjectId",
              sid,
              "examType",
              i == 0 ? "math1" : categories[i],
              "year",
              2027,
              "edition",
              "local-v1",
              "nodes",
              arr(
                  obj(
                      "id",
                      kid,
                      "parentId",
                      null,
                      "name",
                      names[i],
                      "depth",
                      0,
                      "order",
                      0,
                      "prerequisiteIds",
                      i == 0 ? arr(powerFunction) : arr(),
                      "category",
                      i == 0 || i == 3 ? "calculation" : i == 1 ? "memorization" : "concept",
                      "level",
                      1,
                      "knowledgeVersion",
                      1,
                      "subjectId",
                      sid)),
              "sources",
              arr(),
              "category",
              categories[i]);
      if (i == 0)
        ((ArrayNode) tree.get("nodes")).add(obj("id", powerFunction, "parentId", null,
            "name", "幂函数", "depth", 0, "order", 1, "subjectId", sid,
            "prerequisiteIds", arr(), "category", "concept", "level", 1, "knowledgeVersion", 1));
      String treeKey =
          i < 3 ? categories[i] + ":" + (i == 0 ? "math1" : categories[i]) + ":2027" : sid;
      db.create("knowledge_trees", treeKey, "public", tree);
      for (int number = 0; number < 3; number++) {
        String qid = String.format("50000000-0000-4000-8000-%012d", i * 10 + number + 1),
            vid = String.format("51000000-0000-4000-8000-%012d", i * 10 + number + 1);
        String[][] stems = {
          {"函数 f(x)=x² 在 x=1 处的导数是多少？", "函数 f(x)=x³ 在 x=2 处的导数是多少？", "函数 f(x)=2x+3 的导数是多少？"},
          {"单词 consistent 表示什么？", "单词 significant 表示什么？", "单词 approach 的常见名词含义是什么？"},
          {"理论学习应重视哪一种方法？", "认识的基础是什么？", "社会意识与社会存在的关系是什么？"},
          {"顺序表按下标访问的时间复杂度是什么？", "栈的基本访问规则是什么？", "二分查找需要什么前提？"}
        };
        String[][][] choices = {
          {{"1", "2", "3", "4"}, {"6", "12", "8", "4"}, {"3", "2", "0", "5"}},
          {{"随机的", "一致的", "临时的", "相反的"}, {"模糊的", "重要的", "罕见的", "微小的"}, {"结果", "方法", "距离", "障碍"}},
          {{"孤立记忆", "理论联系实际", "只背答案", "忽略概念"}, {"直觉", "实践", "幻想", "命令"}, {"社会意识决定社会存在", "社会存在决定社会意识", "二者没有联系", "二者完全相同"}},
          {{"O(n)", "O(1)", "O(log n)", "O(n²)"}, {"先进先出", "后进先出", "随机访问", "按值排序"}, {"元素互不相同", "序列有序", "长度为偶数", "元素全为正数"}}
        };
        String stem = "【本地自编练习】" + stems[i][number];
        String[] opts = choices[i][number];
        ArrayNode options = arr();
        for (int k = 0; k < 4; k++)
          options.add(obj("id", String.valueOf((char) ('A' + k)), "text", opts[k]));
        ObjectNode question =
            obj(
                "id",
                qid,
                "versionId",
                vid,
                "subjectId",
                sid,
                "knowledgeId",
                kid,
                "knowledgeVersion",
                1,
                "kind",
                "singleChoice",
                "stem",
                stem,
                "options",
                options,
                "difficulty",
                "medium",
                "maxScore",
                5,
                "sources",
                arr());
        ObjectNode explanation =
            obj(
                "kind",
                "explanation",
                "title",
                names[i] + "：样例讲解",
                "summary",
                i == 0 ? List.of("幂函数求导后代入 x=1，得到 2。", "幂函数求导后代入 x=2，得到 12。", "一次函数的导数是一次项系数 2。").get(number)
                    : "结合概念定义判断，正确答案为 " + opts[1] + "。",
                "steps",
                arr("先识别题目考查的知识点。", "根据定义与条件逐项检查。"),
                "hints",
                arr("先写出定义和已知条件。"),
                "method",
                "定义与条件分析",
                "sources",
                arr(),
                "modelVersion",
                "authored-local-v1");
        db.create(
            "questions",
            vid,
            "public",
            obj(
                "question",
                question,
                "correctAnswer",
                obj("kind", "singleChoice", "optionId", "B"),
                "explanation",
                explanation,
                "year",
                2026));
      }
      if (i < 3) {
        String pid = String.format("60000000-0000-4000-8000-%012d", i + 1),
            pv = String.format("61000000-0000-4000-8000-%012d", i + 1);
        ArrayNode versions = arr();
        for (int n = 0; n < 3; n++)
          versions.add(String.format("51000000-0000-4000-8000-%012d", i * 10 + n + 1));
        ObjectNode paper =
            obj(
                "id",
                pid,
                "versionId",
                pv,
                "title",
                "本地联调练习卷（非全真试卷）",
                "subject",
                categories[i],
                "examType",
                i == 0 ? "math1" : categories[i],
                "year",
                2027,
                "durationMinutes",
                30,
                "maxScore",
                15,
                "questionCount",
                3,
                "sources",
                arr());
        db.create("papers", pv, "public", obj("paper", paper, "questionVersionIds", versions));
      }
    }
    String book = "70000000-0000-4000-8000-000000000001",
        chapter = "71000000-0000-4000-8000-000000000001";
    db.create(
        "subjects",
        PROFESSIONAL,
        "public",
        obj(
            "id",
            PROFESSIONAL,
            "name",
            "数据结构（本地示例）",
            "discipline",
            "computer",
            "programId",
            PROGRAM,
            "year",
            2027,
            "bookIds",
            arr(book)));
    db.create(
        "books",
        book,
        "public",
        obj(
            "id",
            book,
            "edition",
            "local-v1",
            "title",
            "课程联调资料",
            "chapters",
            arr(obj("id", chapter, "title", "顺序表", "content", "顺序存储结构通过连续地址与下标实现常数时间访问。"))));
    String nid = "80000000-0000-4000-8000-000000000001";
    ObjectNode notice =
        obj(
            "id",
            nid,
            "title",
            "本地联调样例通知",
            "content",
            "此为测试数据，不包含真实报名日期。请以研招网和院校官方通知为准。",
            "programId",
            null,
            "region",
            null,
            "year",
            2027,
            "category",
            "policy",
            "publishedAt",
            now(),
            "sources",
            arr(),
            "version",
            1);
    db.create("notices", nid, "public", notice);
    db.create("notice_revisions", nid + ":1", "public", notice);
    for (String type : List.of("registration", "confirmation", "admissionTicket", "exam")) {
      String mid = id();
      db.create(
          "milestones",
          mid,
          "public",
          obj(
              "id",
              mid,
              "type",
              type,
              "year",
              2027,
              "region",
              null,
              "programId",
              null,
              "startsAt",
              null,
              "endsAt",
              null,
              "verified",
              false,
              "sources",
              arr(),
              "version",
              1));
    }
  }

  /**
   * 检查本地示例账号是否存在，仅在需要新建时校验初始化密码，保留已有账号及口令。
   *
   * @param uid 当前用户 ID
   * @param login 测试或初始化账号的登录名
   * @param display 账号或结果显示文本
   */
  private void account(String uid, String login, String display) { // 检查本地示例账号是否存在，仅在需要新建时校验初始化密码，保留已有账号及口令。
    accounts.create(
        new UserAccount(
            uid, login, display, new BCryptPasswordEncoder(12).encode(studentPassword)));
    identities.markDevelopmentAccount(uid, login + "@example.test");
    ObjectNode profile =
        obj(
            "user",
            obj("id", uid, "loginName", login, "displayName", display),
            "undergraduateMajor",
            "尚未填写",
            "targetProgramId",
            null,
            "targetDate",
            null,
            "dailyMinutes",
            120,
            "timezone",
            "Asia/Shanghai",
            "baseline",
            arr(),
            "activePlanId",
            null,
            "version",
            1);
    db.create("profiles", uid, uid, profile);
  }
}
