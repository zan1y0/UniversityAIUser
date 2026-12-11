/**
 * 文件说明：用户行为事件字典，定义 22 个事件名、属性白名单与类型范围，供接入层校验和清洗。
 */
package com.kaoyan.ai.service.behavior;

import static com.kaoyan.ai.common.Jsons.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.*;
import java.util.*;

/**
 * 用户行为事件字典：哪些事件可采、每个事件允许哪些属性、属性类型与取值范围。
 * <p>未知事件整条拒收；未知属性或类型不符的属性丢弃，不阻断同批其它事件。</p>
 */
public final class BehaviorEventCatalog {
  public enum Kind {
    TEXT,
    BOOL,
    NUMBER,
    ARRAY
  }

  public record Spec(Kind kind, double min, double max, int maxLength) {
    static Spec text(int maxLength) {
      return new Spec(Kind.TEXT, 0, 0, maxLength);
    }

    static Spec bool() {
      return new Spec(Kind.BOOL, 0, 0, 0);
    }

    static Spec number(double min, double max) {
      return new Spec(Kind.NUMBER, min, max, 0);
    }

    static Spec array() {
      return new Spec(Kind.ARRAY, 0, 0, 0);
    }
  }

  private static final Map<String, Map<String, Spec>> EVENTS = new HashMap<>();

  private static void event(String name, Object... pairs) {
    Map<String, Spec> props = new LinkedHashMap<>();
    for (int i = 0; i < pairs.length; i += 2)
      props.put(pairs[i].toString(), (Spec) pairs[i + 1]);
    EVENTS.put(name, props);
  }

  static {
    event("page_view", "entry", Spec.text(32), "referrerPath", Spec.text(128));
    event("page_leave", "dwellMs", Spec.number(0, 86400000), "scrollPct", Spec.number(0, 100),
        "exit", Spec.text(16));
    event("plan_generate", "ok", Spec.bool(), "jobMs", Spec.number(0, 600000),
        "taskCount", Spec.number(0, 500), "dailyMinutes", Spec.number(1, 1440));
    event("plan_confirm", "elapsedSinceGenerateMs", Spec.number(0, 604800000),
        "taskCount", Spec.number(0, 500));
    event("task_complete", "overdue", Spec.bool(), "plannedMinutes", Spec.number(1, 1440),
        "sameDay", Spec.bool());
    event("practice_start", "practiceType", Spec.text(16), "difficulty", Spec.text(16),
        "withKnowledge", Spec.bool(), "questionCount", Spec.number(1, 100));
    event("answer_submit", "correct", Spec.bool(), "elapsedMs", Spec.number(0, 3600000),
        "changedCount", Spec.number(0, 10), "attemptNo", Spec.number(1, 100),
        "kind", Spec.text(24), "attemptId", Spec.text(36), "questionId", Spec.text(36),
        "recommendationId", Spec.text(36), "subjectId", Spec.text(36),
        "knowledgeId", Spec.text(36), "difficulty", Spec.text(16),
        "viewedExplanation", Spec.bool(), "independent", Spec.bool(), "origin", Spec.text(24),
        "level", Spec.number(1, 3));
    event("card_exposure", "itemId", Spec.text(36), "itemType", Spec.text(24),
        "source", Spec.text(32), "recommendationId", Spec.text(36),
        "subjectId", Spec.text(36), "knowledgeId", Spec.text(36), "kind", Spec.text(24),
        "difficulty", Spec.text(16), "position", Spec.number(0, 100));
    event("item_click", "itemId", Spec.text(36), "itemType", Spec.text(24),
        "source", Spec.text(32), "recommendationId", Spec.text(36),
        "subjectId", Spec.text(36), "knowledgeId", Spec.text(36), "kind", Spec.text(24),
        "difficulty", Spec.text(16), "position", Spec.number(0, 100));
    event("detail_view", "itemId", Spec.text(36), "itemType", Spec.text(24),
        "source", Spec.text(32), "dwellMs", Spec.number(0, 86400000));
    event("search_submit", "queryLength", Spec.number(0, 200), "filterCount", Spec.number(0, 20),
        "resultCount", Spec.number(0, 10000), "durationMs", Spec.number(0, 120000));
    event("dwell", "dwellMs", Spec.number(0, 86400000), "visibleMs", Spec.number(0, 86400000),
        "activeMs", Spec.number(0, 86400000), "idleMs", Spec.number(0, 86400000),
        "pausedCount", Spec.number(0, 1000), "itemId", Spec.text(36),
        "itemType", Spec.text(24), "source", Spec.text(32));
    event("explanation_view", "dwellMs", Spec.number(0, 3600000), "itemId", Spec.text(36),
        "attemptId", Spec.text(36));
    event("like_toggle", "action", Spec.text(8), "targetType", Spec.text(24),
        "itemId", Spec.text(36), "source", Spec.text(32));
    event("favorite_toggle", "action", Spec.text(8), "targetType", Spec.text(24),
        "itemId", Spec.text(36), "source", Spec.text(32));
    event("share", "channel", Spec.text(16), "targetType", Spec.text(24),
        "itemId", Spec.text(36), "source", Spec.text(32));
    event("recommendation_exposure", "recommendationId", Spec.text(36),
        "attemptId", Spec.text(36), "itemCount", Spec.number(0, 20),
        "source", Spec.text(32));
    event("recommendation_click", "recommendationId", Spec.text(36),
        "attemptId", Spec.text(36), "itemId", Spec.text(36), "source", Spec.text(32));
    event("recommendation_dismiss", "recommendationId", Spec.text(36),
        "attemptId", Spec.text(36), "source", Spec.text(32));
    event("qa_ask", "inputChars", Spec.number(1, 10000), "hasImage", Spec.bool(),
        "usedRecognition", Spec.bool(), "waitedMs", Spec.number(0, 600000),
        "cancelled", Spec.bool(), "result", Spec.text(16));
    event("exam_session", "phase", Spec.text(16), "answeredRatio", Spec.number(0, 1),
        "remainingSec", Spec.number(0, 36000), "elapsedMs", Spec.number(0, 36000000),
        "questionCount", Spec.number(1, 200));
    event("school_search", "filterCount", Spec.number(0, 10), "resultCount", Spec.number(0, 10000),
        "year", Spec.number(2000, 2100), "durationMs", Spec.number(0, 60000));
    event("api_error", "op", Spec.text(32), "httpStatus", Spec.number(400, 599),
        "bizCode", Spec.text(64), "durationMs", Spec.number(0, 60000));
    event("empty_state", "scene", Spec.text(64));
    event("task_edit", "field", Spec.text(24), "deltaMinutes", Spec.number(-1440, 1440));
    event("wrong_review", "daysSinceFirstWrong", Spec.number(0, 3650),
        "historyOpened", Spec.bool(), "attemptCount", Spec.number(0, 100));
    event("recognition_done", "confidence", Spec.number(0, 1), "edited", Spec.bool(),
        "ok", Spec.bool());
    event("school_compare", "count", Spec.number(2, 4));
    event("profile_update", "changedFields", Spec.array(), "hasTargetProgram", Spec.bool());
    event("news_follow_update", "programCount", Spec.number(0, 100), "regionSet", Spec.bool(),
        "year", Spec.number(2000, 2100));
    event("notice_version_compare", "versionGap", Spec.number(1, 1000),
        "changedFieldCount", Spec.number(0, 4));
    event("message_send", "channel", Spec.text(16), "chars", Spec.number(1, 2000));
    event("form_invalid", "form", Spec.text(64), "field", Spec.text(64));
    event("slow_request", "op", Spec.text(32), "durationMs", Spec.number(3000, 120000));
    event("card_exposure", "position", Spec.number(-200000, 200000));
    event("recommendation_click", "itemCount", Spec.number(0, 100));
    event("explanation_view", "from", Spec.text(16));
    event("share", "channel", Spec.text(16), "targetType", Spec.text(16));
    event("like_toggle", "action", Spec.text(8), "targetType", Spec.text(16));
    event("favorite_toggle", "action", Spec.text(8), "targetType", Spec.text(16));
  }

  private BehaviorEventCatalog() {}

  /**
   * 判断事件名是否在字典内。
   *
   * @param name 事件名
   * @return 在字典内返回 true
   */
  public static boolean known(String name) {
    return name != null && EVENTS.containsKey(name);
  }

  /**
   * 返回全部合法事件名，供文档与测试使用。
   *
   * @return 不可变事件名集合
   */
  public static Set<String> names() {
    return Collections.unmodifiableSet(EVENTS.keySet());
  }

  /**
   * 按事件白名单清洗属性：未知字段与类型不符的字段被丢弃。
   *
   * @param name 事件名
   * @param props 客户端提交的属性
   * @return 清洗结果，dropped 记录被丢弃的字段数
   */
  public static Sanitized sanitize(String name, JsonNode props) {
    ObjectNode out = obj();
    int dropped = 0;
    Map<String, Spec> allowed = EVENTS.getOrDefault(name, Map.of());
    if (props != null && props.isObject()) {
      var fields = props.fields();
      while (fields.hasNext()) {
        var e = fields.next();
        Spec spec = allowed.get(e.getKey());
        if (spec == null) {
          dropped++;
          continue;
        }
        if (!fits(spec, e.getValue())) {
          dropped++;
          continue;
        }
        out.set(e.getKey(), e.getValue());
      }
    } else if (props != null && !props.isNull()) {
      dropped++;
    }
    return new Sanitized(out, dropped);
  }

  private static boolean fits(Spec spec, JsonNode v) {
    return switch (spec.kind()) {
      case TEXT -> v.isTextual() && v.asText().length() <= spec.maxLength();
      case BOOL -> v.isBoolean();
      case NUMBER -> v.isNumber() && v.asDouble() >= spec.min() && v.asDouble() <= spec.max();
      case ARRAY -> v.isArray() && v.size() >= 1 && v.size() <= 20;
    };
  }

  /**
   * 依据路由推断模块号，无法判断时返回 null。
   *
   * @param page 站内路由 path
   * @return 模块号
   */
  public static String moduleOf(String page) {
    if (page == null) return null;
    if (page.startsWith("/practice")) return "M06";
    if (page.startsWith("/qa")) return "M05";
    if (page.startsWith("/exams")) return "M08";
    if (page.startsWith("/interview")) return "M09";
    if (page.startsWith("/planning")) return "M07";
    if (page.startsWith("/public-courses")) return "M03";
    if (page.startsWith("/professional-courses")) return "M04";
    if (page.startsWith("/schools")) return "M02";
    if (page.startsWith("/dashboard")) return "M10";
    if (page.startsWith("/news")) return "M11";
    if (page.startsWith("/messages")) return "C01";
    if (page.startsWith("/teacher") || page.startsWith("/teaching")) return "T01";
    return null;
  }

  public record Sanitized(ObjectNode props, int dropped) {}
}
