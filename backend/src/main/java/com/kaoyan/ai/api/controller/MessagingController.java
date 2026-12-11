/**
 * 文件说明：站内消息 HTTP 接口入口，提供好友、会话、聊天、通知及消息 SSE 订阅功能。
 */
package com.kaoyan.ai.api.controller;

import static com.kaoyan.ai.common.Jsons.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.kaoyan.ai.api.contract.ContractRegistry;
import com.kaoyan.ai.service.auth.SessionService;
import com.kaoyan.ai.service.messaging.MessagingEvents;
import com.kaoyan.ai.service.messaging.MessagingService;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * 站内消息 HTTP 接口入口，提供好友、会话、聊天、通知及消息 SSE 订阅功能。
 * <p>职责边界：接收和绑定 HTTP 参数，读取当前请求身份并调用业务服务；数据持久化和核心业务规则由下层服务处理。</p>
 * <p>接口范围：{@code GET /api/v1/messages/overview}；{@code GET /api/v1/messages/users}；{@code GET /api/v1/messages/friends}；{@code DELETE /api/v1/messages/friends/{id}}；{@code GET /api/v1/messages/requests}；{@code POST /api/v1/messages/requests}；{@code POST /api/v1/messages/requests/{id}/respond}；{@code GET /api/v1/messages/conversations}；{@code GET /api/v1/messages/chats/{id}}；{@code POST /api/v1/messages/chats/{id}}；{@code POST /api/v1/messages/chats/{id}/read}；{@code GET /api/v1/messages/notices}；{@code POST /api/v1/messages/notices/{id}/read}；{@code POST /api/v1/messages/notices/read-all}；{@code GET /api/v1/messages/events}。</p>
 * <p>主要协作依赖：{@code MessagingService messages}；{@code MessagingEvents events}；{@code SessionService sessions}；{@code ContractRegistry contract}。</p>
 */
@RestController
@RequestMapping("/api/v1/messages")
public class MessagingController {
  private final MessagingService messages;
  private final MessagingEvents events;
  private final SessionService sessions;
  private final ContractRegistry contract;
  /**
   * 创建MessagingController实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
   *
   * @param messages 站内消息业务服务
   * @param events 持久化事件发布和 SSE 推送服务
   * @param sessions 请求身份和会话辅助服务
   * @param contract OpenAPI 契约注册及校验组件
   */
  public MessagingController(MessagingService messages, MessagingEvents events, SessionService sessions, ContractRegistry contract) {
    this.messages = messages; this.events = events; this.sessions = sessions; this.contract = contract;
  }
  /**
   * 读取当前已认证用户标识，作为好友、会话和通知的访问归属。
   *
   * @param r 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @param operation 业务操作标识
   * @param body 请求正文或待写入的业务 JSON
   * @param path 请求路径或资源路径
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   */
  private String user(HttpServletRequest r, String operation, JsonNode body, Map<String,String> path) {
    contract.request(operation, body == null ? com.fasterxml.jackson.databind.node.NullNode.instance : body, path, r);
    contract.query(operation, r);
    r.setAttribute("messageOperation", operation);
    return sessions.user(r);
  }
  /**
   * 封装消息业务成功结果，补充统一状态和请求追踪标识。
   *
   * @param r 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @param data 当前流程的业务数据
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  private ResponseEntity<?> ok(HttpServletRequest r, JsonNode data) {
    var response = obj("code", "OK", "message", "操作成功", "data", data, "traceId", r.getAttribute("traceId"));
    contract.response((String) r.getAttribute("messageOperation"), response);
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(response);
  }
  /**
   * 未读数与消息状态摘要；提取当前请求参数并委托对应业务服务，返回约定的接口响应。
   * <p>HTTP 接口：{@code GET /api/v1/messages/overview}；操作标识：{@code msg001}。</p>
   * <p>契约说明：未读数与消息状态摘要。仅学生/教师可用，使用当前认证身份及现有 CSRF 保护。</p>
   * <p>响应约定：200 操作成功。</p>
   *
   * @param r 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @GetMapping("/overview") public ResponseEntity<?> overview(HttpServletRequest r) { return ok(r, messages.overview(user(r, "msg001", null, Map.of()))); }
  /**
   * 按完整邮箱或用户 ID 查找好友；提取当前请求参数并委托对应业务服务，返回约定的接口响应。
   * <p>HTTP 接口：{@code GET /api/v1/messages/users}；操作标识：{@code msg002}。</p>
   * <p>契约说明：按完整邮箱或用户 ID 查找好友。仅学生/教师可用，使用当前认证身份及现有 CSRF 保护。</p>
   * <p>请求参数：query q（必填）。</p>
   * <p>响应约定：200 操作成功。</p>
   *
   * @param q 用户检索关键字
   * @param r 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @GetMapping("/users") public ResponseEntity<?> users(@RequestParam(defaultValue="") String q, HttpServletRequest r) { return ok(r, messages.search(user(r, "msg002", null, Map.of()), q)); }
  /**
   * 查看通讯录；提取当前请求参数并委托对应业务服务，返回约定的接口响应。
   * <p>HTTP 接口：{@code GET /api/v1/messages/friends}；操作标识：{@code msg003}。</p>
   * <p>契约说明：查看通讯录。仅学生/教师可用，使用当前认证身份及现有 CSRF 保护。</p>
   * <p>响应约定：200 操作成功。</p>
   *
   * @param r 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @GetMapping("/friends") public ResponseEntity<?> friends(HttpServletRequest r) { return ok(r, messages.friends(user(r, "msg003", null, Map.of()))); }
  /**
   * 删除好友并保留历史；提取当前请求参数并委托对应业务服务，返回约定的接口响应。
   * <p>HTTP 接口：{@code DELETE /api/v1/messages/friends/{id}}；操作标识：{@code msg004}。</p>
   * <p>契约说明：删除好友并保留历史。仅学生/教师可用，使用当前认证身份及现有 CSRF 保护。</p>
   * <p>请求参数：path id（必填）；header X-CSRF-Token（必填）。</p>
   * <p>响应约定：200 操作成功。</p>
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param r 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @DeleteMapping("/friends/{id}") public ResponseEntity<?> remove(@PathVariable String id, HttpServletRequest r) { return ok(r, messages.removeFriend(user(r, "msg004", null, Map.of("id", id)), id)); }
  /**
   * 查看收发好友申请；提取当前请求参数并委托对应业务服务，返回约定的接口响应。
   * <p>HTTP 接口：{@code GET /api/v1/messages/requests}；操作标识：{@code msg005}。</p>
   * <p>契约说明：查看收发好友申请。仅学生/教师可用，使用当前认证身份及现有 CSRF 保护。</p>
   * <p>响应约定：200 操作成功。</p>
   *
   * @param r 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @GetMapping("/requests") public ResponseEntity<?> requests(HttpServletRequest r) { return ok(r, messages.requests(user(r, "msg005", null, Map.of()))); }
  /**
   * 发送好友验证申请；提取当前请求参数并委托对应业务服务，返回约定的接口响应。
   * <p>HTTP 接口：{@code POST /api/v1/messages/requests}；操作标识：{@code msg006}。</p>
   * <p>契约说明：发送好友验证申请。仅学生/教师可用，使用当前认证身份及现有 CSRF 保护。</p>
   * <p>请求参数：header X-CSRF-Token（必填）。</p>
   * <p>请求正文：application/json，模型 MsgApplyInput。</p>
   * <p>响应约定：200 操作成功。</p>
   *
   * @param body 请求正文或待写入的业务 JSON
   * @param r 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @PostMapping("/requests") public ResponseEntity<?> apply(@RequestBody JsonNode body, HttpServletRequest r) { return ok(r, messages.apply(user(r, "msg006", body, Map.of()), body)); }
  /**
   * 接受或拒绝好友申请；提取当前请求参数并委托对应业务服务，返回约定的接口响应。
   * <p>HTTP 接口：{@code POST /api/v1/messages/requests/{id}/respond}；操作标识：{@code msg007}。</p>
   * <p>契约说明：接受或拒绝好友申请。仅学生/教师可用，使用当前认证身份及现有 CSRF 保护。</p>
   * <p>请求参数：path id（必填）；header X-CSRF-Token（必填）。</p>
   * <p>请求正文：application/json，模型 MsgRespondInput。</p>
   * <p>响应约定：200 操作成功。</p>
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param body 请求正文或待写入的业务 JSON
   * @param r 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @PostMapping("/requests/{id}/respond") public ResponseEntity<?> respond(@PathVariable String id, @RequestBody JsonNode body, HttpServletRequest r) { return ok(r, messages.respond(user(r, "msg007", body, Map.of("id", id)), id, body)); }
  /**
   * 查看最近会话及未读数；提取当前请求参数并委托对应业务服务，返回约定的接口响应。
   * <p>HTTP 接口：{@code GET /api/v1/messages/conversations}；操作标识：{@code msg008}。</p>
   * <p>契约说明：查看最近会话及未读数。仅学生/教师可用，使用当前认证身份及现有 CSRF 保护。</p>
   * <p>响应约定：200 操作成功。</p>
   *
   * @param r 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @GetMapping("/conversations") public ResponseEntity<?> conversations(HttpServletRequest r) { return ok(r, messages.conversations(user(r, "msg008", null, Map.of()))); }
  /**
   * 分页读取私聊历史；提取当前请求参数并委托对应业务服务，返回约定的接口响应。
   * <p>HTTP 接口：{@code GET /api/v1/messages/chats/{id}}；操作标识：{@code msg009}。</p>
   * <p>契约说明：分页读取私聊历史。仅学生/教师可用，使用当前认证身份及现有 CSRF 保护。</p>
   * <p>请求参数：query before（可选）；query limit（可选）；path id（必填）。</p>
   * <p>响应约定：200 操作成功。</p>
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param before 分页消息游标或变更前值
   * @param limit 允许返回的最大条数
   * @param r 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @GetMapping("/chats/{id}") public ResponseEntity<?> history(@PathVariable String id,
      @RequestParam(defaultValue="9223372036854775807") long before, @RequestParam(defaultValue="30") int limit, HttpServletRequest r) {
    return ok(r, messages.history(user(r, "msg009", null, Map.of("id", id)), id, before, limit));
  }
  /**
   * 向好友发送文字消息；提取当前请求参数并委托对应业务服务，返回约定的接口响应。
   * <p>HTTP 接口：{@code POST /api/v1/messages/chats/{id}}；操作标识：{@code msg010}。</p>
   * <p>契约说明：向好友发送文字消息。仅学生/教师可用，使用当前认证身份及现有 CSRF 保护。</p>
   * <p>请求参数：path id（必填）；header X-CSRF-Token（必填）。</p>
   * <p>请求正文：application/json，模型 MsgSendInput。</p>
   * <p>响应约定：200 操作成功。</p>
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param body 请求正文或待写入的业务 JSON
   * @param r 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @PostMapping("/chats/{id}") public ResponseEntity<?> send(@PathVariable String id, @RequestBody JsonNode body, HttpServletRequest r) { return ok(r, messages.send(user(r, "msg010", body, Map.of("id", id)), id, body)); }
  /**
   * 更新会话阅读位置；提取当前请求参数并委托对应业务服务，返回约定的接口响应。
   * <p>HTTP 接口：{@code POST /api/v1/messages/chats/{id}/read}；操作标识：{@code msg011}。</p>
   * <p>契约说明：更新会话阅读位置。仅学生/教师可用，使用当前认证身份及现有 CSRF 保护。</p>
   * <p>请求参数：path id（必填）；header X-CSRF-Token（必填）。</p>
   * <p>请求正文：application/json，模型 MsgReadInput。</p>
   * <p>响应约定：200 操作成功。</p>
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param body 请求正文或待写入的业务 JSON
   * @param r 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @PostMapping("/chats/{id}/read") public ResponseEntity<?> readChat(@PathVariable String id, @RequestBody JsonNode body, HttpServletRequest r) { return ok(r, messages.readChat(user(r, "msg011", body, Map.of("id", id)), id, body)); }
  /**
   * 分页查看教学通知；提取当前请求参数并委托对应业务服务，返回约定的接口响应。
   * <p>HTTP 接口：{@code GET /api/v1/messages/notices}；操作标识：{@code msg012}。</p>
   * <p>契约说明：分页查看教学通知。仅学生/教师可用，使用当前认证身份及现有 CSRF 保护。</p>
   * <p>请求参数：query before（可选）；query limit（可选）。</p>
   * <p>响应约定：200 操作成功。</p>
   *
   * @param before 分页消息游标或变更前值
   * @param limit 允许返回的最大条数
   * @param r 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @GetMapping("/notices") public ResponseEntity<?> notices(@RequestParam(defaultValue="9223372036854775807") long before,
      @RequestParam(defaultValue="30") int limit, HttpServletRequest r) { return ok(r, messages.notices(user(r, "msg012", null, Map.of()), before, limit)); }
  /**
   * 阅读本人的教学通知；提取当前请求参数并委托对应业务服务，返回约定的接口响应。
   * <p>HTTP 接口：{@code POST /api/v1/messages/notices/{id}/read}；操作标识：{@code msg013}。</p>
   * <p>契约说明：阅读本人的教学通知。仅学生/教师可用，使用当前认证身份及现有 CSRF 保护。</p>
   * <p>请求参数：path id（必填）；header X-CSRF-Token（必填）。</p>
   * <p>响应约定：200 操作成功。</p>
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param r 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @PostMapping("/notices/{id}/read") public ResponseEntity<?> readNotice(@PathVariable long id, HttpServletRequest r) { return ok(r, messages.readNotice(user(r, "msg013", null, Map.of("id", Long.toString(id))), id)); }
  /**
   * 标记本人教学通知全部已读；提取当前请求参数并委托对应业务服务，返回约定的接口响应。
   * <p>HTTP 接口：{@code POST /api/v1/messages/notices/read-all}；操作标识：{@code msg014}。</p>
   * <p>契约说明：标记本人教学通知全部已读。仅学生/教师可用，使用当前认证身份及现有 CSRF 保护。</p>
   * <p>请求参数：header X-CSRF-Token（必填）。</p>
   * <p>响应约定：200 操作成功。</p>
   *
   * @param r 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @PostMapping("/notices/read-all") public ResponseEntity<?> readAll(HttpServletRequest r) { return ok(r, messages.readAllNotices(user(r, "msg014", null, Map.of()))); }
  /**
   * 建立当前用户站内消息 SSE 订阅，由消息事件服务负责身份复核及连接生命周期。
   * <p>HTTP 接口：{@code GET /api/v1/messages/events}；操作标识：{@code msg015}。</p>
   * <p>契约说明：订阅消息状态变更 SSE。仅学生/教师可用，使用当前认证身份及现有 CSRF 保护。</p>
   * <p>响应约定：200 changed 事件仅提示状态变化；重连后重新读取数据库记录，不携带消息正文。。</p>
   *
   * @param r 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @GetMapping(value="/events", produces=MediaType.TEXT_EVENT_STREAM_VALUE)
  public ResponseEntity<SseEmitter> events(HttpServletRequest r) {
    user(r, "msg015", null, Map.of());
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).header("X-Accel-Buffering", "no").body(events.subscribe(r));
  }
}
