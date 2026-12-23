/**
 * 文件说明：政策及院校通知业务服务，读取公共通知和用户相关状态，按契约操作组织查询响应。
 */
package com.kaoyan.ai.service.news.impl;

import com.kaoyan.ai.service.news.NewsService;
import com.kaoyan.ai.service.news.NewsAudience;

import static com.kaoyan.ai.common.util.Jsons.*;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.kaoyan.ai.repository.record.RecordRepository;
import com.kaoyan.ai.service.catalog.CatalogService;
import com.kaoyan.ai.service.dispatch.DomainContext;
import java.util.*;
import org.springframework.stereotype.Service;

/**
 * 政策及院校通知业务服务，读取公共通知和用户相关状态，按契约操作组织查询响应。
 * <p>调用方式：由接口执行器、Controller 或其他业务组件调用；带权限、事务和调度注解的方法以对应注解为执行边界。</p>
 * <p>主要协作依赖：{@code RecordRepository db}；{@code CatalogService catalog}。</p>
 */
@Service("newsService")
public class NewsServiceImpl implements NewsService {
  private final RecordRepository db;
  private final CatalogService catalog;

  /**
   * 创建NewsService实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
   *
   * @param db 业务持久化访问组件
   * @param catalog 公共目录查询服务
   */
  public NewsServiceImpl(RecordRepository db, CatalogService catalog) { // 初始化NewsService，保存依赖或初始数据。
    this.db = db;
    this.catalog = catalog;
  }

  /**
   * 读取当前用户关注的通知或院校范围，供通知查询和关注操作使用。
   *
   * @param uid 当前用户 ID
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  private ObjectNode follows(String uid) { // 读取当前用户关注的通知或院校范围，供通知查询和关注操作使用。
    var old = db.find("news_follows", uid, uid);
    if (old.isPresent()) return old.get();
    ObjectNode n =
        obj("programIds", arr(), "region", null, "year", today().getYear() + 1, "version", 1);
    db.create("news_follows", uid, uid, n);
    return n;
  }

  /**
   * 根据操作标识分派本领域请求，校验相应输入和资源状态后返回对应业务结果。
   *
   * @param op OpenAPI operationId，用于定位契约和业务分支
   * @param c 领域请求上下文，包含用户及请求参数
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  public JsonNode execute(String op, DomainContext c) { // 根据操作标识分派本领域请求，校验相应输入和资源状态后返回对应业务结果。
    String user = c.user();
    JsonNode q = c.query();
    return switch (op) {
      case "op075" -> {
          var scope = scope(q, user);
          yield page(
              catalog.records("notices").stream()
                  .filter(x -> x.path("year").asInt() == q.path("year").asInt())
                  .filter(scope)
                  .sorted(Comparator.comparing((JsonNode x) -> x.path("publishedAt").asText()).reversed()
                      .thenComparing(x -> x.path("id").asText()))
                  .toList(),
              q);
      }
      case "op076" -> {
        ObjectNode notice = db.publicGet("notices", c.path("id"));
        int from = q.path("fromVersion").asInt(), to = q.path("toVersion").asInt();
        require(from <= to, "版本范围错误");
        JsonNode a = db.publicGet("notice_revisions", c.path("id") + ":" + from),
            b = db.publicGet("notice_revisions", c.path("id") + ":" + to);
        ArrayNode changes = arr();
        for (String key : List.of("title", "content", "publishedAt", "sources"))
          if (!a.path(key).equals(b.path(key)))
            changes.add(
                obj(
                    "field",
                    key,
                    "before",
                    a.path(key).isTextual() ? a.path(key).asText() : a.path(key).toString(),
                    "after",
                    b.path(key).isTextual() ? b.path(key).asText() : b.path(key).toString()));
        yield obj(
            "noticeId",
            c.path("id"),
            "fromVersion",
            from,
            "toVersion",
            to,
            "changes",
            changes,
            "sources",
            notice.get("sources"));
      }
      case "op077" -> follows(user);
      case "op078" -> {
        ObjectNode previous = follows(user);
        int v = previous.path("version").asInt();
        version(previous, c.integer("version"));
        for (JsonNode p : c.body().path("programIds")) catalog.program(p.asText());
        ObjectNode next = (ObjectNode) c.body().deepCopy();
        next.put("version", v + 1);
        db.update("news_follows", user, user, next, v);
        yield next;
      }
      case "op079" -> {
          var scope = scope(q, user);
          yield obj(
              "items",
              catalog.records("milestones").stream()
                  .filter(x -> x.path("year").asInt() == q.path("year").asInt())
                  .filter(scope)
                  .sorted(Comparator.comparing((JsonNode x) -> x.path("verified").asBoolean()).reversed()
                      .thenComparing(Comparator.comparing((JsonNode x) -> !x.path("programId").isNull()).reversed())
                      .thenComparing(Comparator.comparing((JsonNode x) -> !x.path("region").isNull()).reversed())
                      .thenComparing(Comparator.comparing((JsonNode x) -> x.path("sources").path(0).path("retrievedAt").asText()).reversed()))
                  .collect(java.util.stream.Collectors.toMap(
                      x -> x.path("type").asText(), x -> x, (a, b) -> a, LinkedHashMap::new))
                  .values().stream()
                  .toList());
      }
      case "op080" ->
          page(
              db.list("notifications", user).stream()
                  .filter(x -> !q.path("unreadOnly").asBoolean() || !x.path("read").asBoolean())
                  .filter(
                      x ->
                          !q.has("afterEventId")
                              || new java.math.BigInteger(x.path("eventId").asText())
                                      .compareTo(new java.math.BigInteger(c.q("afterEventId")))
                                  > 0)
                  .sorted(java.util.Comparator.comparing(
                      (JsonNode n) -> new java.math.BigInteger(n.path("eventId").asText())).reversed())
                  .toList(),
              q);
      case "op081" -> {
        ObjectNode n = db.get("notifications", c.path("id"), user);
        version(n, c.integer("version"));
        int v = n.path("version").asInt();
        n.put("read", true);
        n.put("readAt", now());
        n.put("version", v + 1);
        db.update("notifications", c.path("id"), user, n, v);
        yield n;
      }
      default -> throw new IllegalArgumentException(op);
    };
  }

  private java.util.function.Predicate<JsonNode> scope(JsonNode query, String user) {
    return NewsAudience.resolve(db, user, query.path("year").asInt(),
        query.path("programId").asText(""), query.path("region").asText(""))::matches;
  }
}
