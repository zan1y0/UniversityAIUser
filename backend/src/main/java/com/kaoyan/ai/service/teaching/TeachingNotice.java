/**
 * 文件说明：教学通知文案工具，统一生成任务标题与班级、班级码、截止时间等通知内容。
 */
package com.kaoyan.ai.service.teaching;

import static com.kaoyan.ai.common.util.Jsons.ZONE;

import java.time.Instant;
import java.time.format.DateTimeFormatter;

/**
 * 教学通知文案工具，统一生成任务标题与班级、班级码、截止时间等通知内容。
 * <p>调用方式：由接口执行器、Controller 或其他业务组件调用；带权限、事务和调度注解的方法以对应注解为执行边界。</p>
 */
public final class TeachingNotice {
  public static final String TYPE = "teaching.task.assigned";
  private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZONE);

  /**
   * 创建TeachingNotice实例，完成默认初始化；工具类的私有构造用于限制外部实例化。
   */
  private TeachingNotice() { // 限制工具类实例化。
  }

  /**
   * 构造或提取业务展示标题，供任务和通知视图共用。
   *
   * @param title 任务、通知或页面标题
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   */
  public static String title(String title) { // 构造或提取业务展示标题，供任务和通知视图共用。
    return "新教学任务：" + title;
  }

  /**
   * 根据班级名称、班级码及截止时间构造教学通知正文。
   *
   * @param className 班级显示名称
   * @param classCode 学生加入班级所用的班级码
   * @param deadline 任务或考试截止时间
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   */
  public static String content(String className, String classCode, String deadline) { // 根据班级名称、班级码及截止时间构造教学通知正文。
    String recipient = className == null ? "分配对象：个人" : "班级：" + className + "（" + classCode + "）";
    return recipient + "\n截止时间：" + TIME.format(Instant.parse(deadline)) + "（北京时间）";
  }
}
