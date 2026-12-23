/**
 * 文件说明：政策数据定时导入服务，从明确配置的本地 JSON 读取已核实信息并更新业务数据。
 */
package com.kaoyan.ai.service.job.impl;

import com.kaoyan.ai.service.job.PolicyImportService;

import static com.kaoyan.ai.common.util.Jsons.*;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.kaoyan.ai.web.contract.ContractRegistry;
import com.kaoyan.ai.repository.record.RecordRepository;
import com.kaoyan.ai.service.event.EventService;
import com.kaoyan.ai.service.news.NewsAudience;
import java.nio.file.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 读取本机明确配置、经人工核实的政策 JSON；不捏造报名日期或抓取来源。
 * 政策数据定时导入服务，从明确配置的本地 JSON 读取已核实信息并更新业务数据。
 * <p>调用方式：由接口执行器、Controller 或其他业务组件调用；带权限、事务和调度注解的方法以对应注解为执行边界。</p>
 * <p>主要协作依赖：{@code RecordRepository db}；{@code ContractRegistry contract}；{@code EventService events}。</p>
 */
@Component
public class PolicyImportServiceImpl implements PolicyImportService {
  private final String source;
  private final RecordRepository db;
  private final ContractRegistry contract;
  private final EventService events;

  /**
   * 创建PolicyImportService实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
   *
   * @param source 请求来源、数据来源或推理来源标识
   * @param db 业务持久化访问组件
   * @param contract OpenAPI 契约注册及校验组件
   * @param events 持久化事件发布和 SSE 推送服务
   */
  public PolicyImportServiceImpl(
      @Value("${app.policy-file:}") String source,
      RecordRepository db,
      ContractRegistry contract,
      EventService events) { // 初始化PolicyImportService，保存依赖或初始数据。
    this.source = source;
    this.db = db;
    this.contract = contract;
    this.events = events;
  }

  /**
   * 定时读取配置的政策数据并更新业务记录，供通知和学习提醒使用。
   * <p>事务边界：在 Spring 管理的事务中执行，具体回滚规则以注解和异常类型为准。</p>
   * <p>调度触发：{@code fixedDelay = 60000}。</p>
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Scheduled(fixedDelay = 60000)
  @Transactional
  public void refresh() throws Exception { // 定时读取配置的政策数据并更新业务记录，供通知和学习提醒使用。
    if (source.isBlank()) return;
    Path file = Path.of(source);
    require(Files.size(file) <= 5000000, "政策文件过大");
    JsonNode feed = parse(Files.readString(file));
    require(feed.isObject() && feed.path("notices").isArray(), "政策文件须包含 notices 数组");
    applyFeed(feed);
  }

  /** 官方文章以固定 ID 更新，仅在正文或结构化日期发生变化时产生新版本。 */
  @Override
  @Transactional
  public void importOfficial(ObjectNode notice, ArrayNode milestones) {
    ArrayNode changedNotices = arr();
    if (prepareVersion("notices", notice)) changedNotices.add(notice);
    ArrayNode changedMilestones = arr();
    for (JsonNode node : milestones) {
      ObjectNode milestone = (ObjectNode) node;
      if (prepareVersion("milestones", milestone)) changedMilestones.add(milestone);
    }
    applyFeed(obj("notices", changedNotices, "milestones", changedMilestones));
  }

  private boolean prepareVersion(String table, ObjectNode next) {
    var old = db.find(table, next.path("id").asText(), "public");
    if (old.isEmpty()) return true;
    ObjectNode previous = old.get();
    int version = previous.path("version").asInt();
    next.put("version", version);
    ObjectNode comparable = next.deepCopy();
    // 抓取时间不是政策变化，比较时保留上次入库时间。
    if (previous.path("sources").size() == 1 && comparable.path("sources").size() == 1) {
      ((ObjectNode) comparable.path("sources").get(0)).set("retrievedAt",
          previous.path("sources").get(0).path("retrievedAt"));
    }
    if (previous.equals(comparable)) return false;
    next.put("version", version + 1);
    return true;
  }

  private void applyFeed(JsonNode feed) {
    for (JsonNode notice : feed.path("notices")) {
      contract.model("Notice", notice);
      require(!notice.path("sources").isEmpty(), "真实政策必须提供可核查来源");
      String nid = notice.path("id").asText();
      var previous = db.find("notices", nid, "public");
      if (previous.isPresent() && notice.equals(previous.get())) continue;
      if (previous.isPresent()) {
        int old = previous.get().path("version").asInt();
        require(notice.path("version").asInt() == old + 1, "政策更新版本必须连续递增");
        db.update("notices", nid, "public", (ObjectNode) notice, old);
      } else {
        require(notice.path("version").asInt() == 1, "新政策版本应为1");
        db.create("notices", nid, "public", notice);
      }
      db.create("notice_revisions", nid + ":" + notice.path("version").asInt(), "public", notice);
      int year = notice.path("year").asInt();
      for (String uid : db.userIds()) {
        var follows = db.find("news_follows", uid, uid);
        if (follows.isPresent() && follows.get().path("year").asInt() != year) continue;
        if (!NewsAudience.resolve(db, uid, year, "", "").matches(notice)) continue;
        db.lockOwner(uid);
        String notification = id();
        String eventId =
            events.publish(
                uid,
                "policy.updated",
                nid,
                notice.path("version").asInt(),
                obj(
                    "noticeId",
                    nid,
                    "notificationId",
                    notification,
                    "noticeVersion",
                    notice.get("version")));
        db.create(
            "notifications",
            notification,
            uid,
            obj(
                "id",
                notification,
                "eventId",
                eventId,
                "type",
                "policy.updated",
                "title",
                notice.get("title"),
                "content",
                "政策信息已更新，请核对官方来源。",
                "resourceId",
                nid,
                "read",
                false,
                "readAt",
                null,
                "createdAt",
                now(),
                "version",
                1));
      }
    }
    for (JsonNode m : feed.path("milestones")) {
      contract.model("Milestone", m);
      require(!m.path("verified").asBoolean() || !m.path("sources").isEmpty(), "已核实时间提醒须提供来源");
      String mid = m.path("id").asText();
      var old = db.find("milestones", mid, "public");
      if (old.isEmpty()) db.create("milestones", mid, "public", m);
      else if (!old.get().equals(m)) {
        require(m.path("version").asInt() == old.get().path("version").asInt() + 1, "时间提醒版本必须连续递增");
        db.update("milestones", mid, "public", (ObjectNode) m, old.get().path("version").asInt());
      }
    }
  }
}
