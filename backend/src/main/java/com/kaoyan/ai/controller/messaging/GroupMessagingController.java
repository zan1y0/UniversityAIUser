/**
 * 文件说明：群聊 HTTP 接口入口，提供建群、群列表、群详情、历史消息、发送和已读位置更新。
 */
package com.kaoyan.ai.controller.messaging;

import static com.kaoyan.ai.common.util.Jsons.obj;

import com.fasterxml.jackson.databind.JsonNode;
import com.kaoyan.ai.service.auth.SessionService;
import com.kaoyan.ai.service.messaging.MessagingService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/**
 * 群聊接口入口。
 * <p>职责边界：只做 HTTP 参数绑定、当前身份获取和统一响应封装；成员校验、幂等、持久化与提交后广播
 * 全部复用 {@link MessagingService}。实时消息仍通过 {@code /api/v1/ws} 的个人队列推送。</p>
 */
@RestController
@RequestMapping("/api/v1/messages/groups")
public class GroupMessagingController {
  private final MessagingService messages;
  private final SessionService sessions;

  /**
   * @param messages 站内消息业务服务
   * @param sessions 当前登录身份解析服务
   */
  public GroupMessagingController(MessagingService messages, SessionService sessions) {
    this.messages = messages;
    this.sessions = sessions;
  }

  /** 当前用户加入的群聊会话列表。 */
  @GetMapping
  public ResponseEntity<?> groups(HttpServletRequest r) {
    return ok(r, messages.groups(sessions.user(r)));
  }

  /** 创建群聊并邀请好友。 */
  @PostMapping
  public ResponseEntity<?> create(@RequestBody JsonNode body, HttpServletRequest r) {
    return ok(r, messages.createGroup(sessions.user(r), body));
  }

  /** 读取群聊基本信息与成员列表。 */
  @GetMapping("/{id}")
  public ResponseEntity<?> detail(@PathVariable String id, HttpServletRequest r) {
    return ok(r, messages.groupDetail(sessions.user(r), id));
  }

  /** 分页读取群聊历史消息。 */
  @GetMapping("/{id}/messages")
  public ResponseEntity<?> history(@PathVariable String id,
      @RequestParam(defaultValue = "9223372036854775807") long before,
      @RequestParam(defaultValue = "30") int limit, HttpServletRequest r) {
    return ok(r, messages.groupHistory(sessions.user(r), id, before, limit));
  }

  /** 通过 REST 发送群聊消息，断线降级与 WebSocket 共用同一条业务链路。 */
  @PostMapping("/{id}/messages")
  public ResponseEntity<?> send(@PathVariable String id, @RequestBody JsonNode body, HttpServletRequest r) {
    return ok(r, messages.sendGroup(sessions.user(r), id, body));
  }

  /** 推进当前用户在群聊中的已读位置。 */
  @PostMapping("/{id}/read")
  public ResponseEntity<?> read(@PathVariable String id, @RequestBody JsonNode body, HttpServletRequest r) {
    return ok(r, messages.readGroup(sessions.user(r), id, body));
  }

  /** 统一响应信封，禁止缓存消息正文。 */
  private ResponseEntity<?> ok(HttpServletRequest r, JsonNode data) {
    var response = obj("code", "OK", "message", "操作成功", "data", data,
        "traceId", r.getAttribute("traceId"));
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(response);
  }
}