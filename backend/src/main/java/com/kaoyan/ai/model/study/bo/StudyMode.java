/**
 * 文件说明：学习模式枚举，定义督促模式的可选取值，供模式配置及提醒策略使用。
 */
package com.kaoyan.ai.model.study.bo;

import com.kaoyan.ai.common.exception.ApiException;
import java.time.Instant;

/**
 * 学习模式枚举，定义督促模式的可选取值，供模式配置及提醒策略使用。
 * <p>调用方式：由接口执行器、Controller 或其他业务组件调用；带权限、事务和调度注解的方法以对应注解为执行边界。</p>
 */
public enum StudyMode {
  SCHOLAR(5, "START_RECOMMENDED", 0),
  GENTLE(10, "START_FIVE", 5),
  STRICT(0, "START_TIMER", 0);

  public final int delay;
  public final String action;
  public final int minutes;

  /**
   * 创建StudyMode实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
   *
   * @param delay 提醒延迟分钟数
   * @param action 当前学习模式对应的任务动作编码
   * @param minutes 专注或学习时长，单位分钟
   */
  StudyMode(int delay, String action, int minutes) { // 初始化StudyMode，保存依赖或初始数据。
    this.delay = delay;
    this.action = action;
    this.minutes = minutes;
  }

  /**
   * 将文本解析为允许的学习模式，非法取值返回 422 输入错误。
   * <p>业务拒绝：VALIDATION_FAILED：请选择学霸、温柔或严管模式。</p>
   *
   * @param value 待校验、转换或保存的值
   * @return 处理得到的 {@code StudyMode} 对象，供调用链后续步骤使用
   */
  public static StudyMode parse(String value) { // 将文本解析为允许的学习模式，非法取值返回 422 输入错误。
    try {
      return valueOf(value);
    } catch (IllegalArgumentException e) {
      throw new ApiException(422, "VALIDATION_FAILED", "请选择学霸、温柔或严管模式");
    }
  }

  /**
   * 按模式延迟、计划时间和前次提醒状态计算是否需要发送当前轮次提醒。
   *
   * @param scheduled 任务计划触发时刻
   * @param now 本次处理采用的当前时刻
   * @param first 首次提醒发送时刻
   * @param secondSent 是否已经发送第二轮提醒
   * @return 本方法计算、读取或保存后返回的数值；单位和含义见方法说明
   */
  public int round(Instant scheduled, Instant now, Instant first, boolean secondSent) { // 按模式延迟、计划时间和前次提醒状态计算是否需要发送当前轮次提醒。
    if (first == null) return now.isBefore(scheduled.plusSeconds(delay * 60L)) ? 0 : 1;
    Instant followup = scheduled.plusSeconds(300);
    return this == STRICT && !secondSent && first.isBefore(followup) && !now.isBefore(followup)
        ? 2 : 0;
  }

  /**
   * 根据学霸、温柔或严管模式生成对应提醒文案和开始建议。
   *
   * @param title 任务、通知或页面标题
   * @param localTime 按业务时区格式化的计划时间
   * @param step 可以立即开始的任务步骤建议
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   */
  public String reminder(String title, String localTime, String step) { // 根据学霸、温柔或严管模式生成对应提醒文案和开始建议。
    return switch (this) {
      case SCHOLAR -> "接下来学「" + title + "」。先确定一个可验收的小目标。";
      case GENTLE -> "「" + title + "」可以从一小步开始：" + step + "。先试 5 分钟。";
      case STRICT -> "「" + title + "」计划 " + localTime + " 开始，当前尚未开始。请立即计时或调整时间。";
    };
  }
}
