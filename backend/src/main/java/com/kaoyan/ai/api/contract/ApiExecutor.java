/**
 * 文件说明：统一接口执行器，按 OpenAPI 操作校验输入、提取身份并分派业务，处理幂等、事务及响应封装。
 */
package com.kaoyan.ai.api.contract;

import static com.kaoyan.ai.common.Jsons.*;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.kaoyan.ai.common.*;
import com.kaoyan.ai.persistence.repository.IdempotencyRepository;
import com.kaoyan.ai.persistence.repository.RecordRepository;
import com.kaoyan.ai.service.auth.SessionService;
import com.kaoyan.ai.service.dispatch.DomainContext;
import com.kaoyan.ai.service.dispatch.DomainDispatcher;
import jakarta.servlet.http.HttpServletRequest;
import java.time.*;
import java.util.*;
import org.springframework.http.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 统一接口执行器，按 OpenAPI 操作校验输入、提取身份并分派业务，处理幂等、事务及响应封装。
 * <p>主要协作依赖：{@code ContractRegistry contract}；{@code SessionService sessions}；{@code RecordRepository db}；{@code DomainDispatcher domain}；{@code IdempotencyRepository idempotency}。</p>
 */
@Service
public class ApiExecutor {
  private final ContractRegistry contract;
  private final SessionService sessions;
  private final RecordRepository db;
  private final DomainDispatcher domain;
  private final IdempotencyRepository idempotency;

  /**
   * 创建ApiExecutor实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
   *
   * @param contract OpenAPI 契约注册及校验组件
   * @param sessions 请求身份和会话辅助服务
   * @param db 业务持久化访问组件
   * @param domain 业务操作分派器
   * @param idempotency 幂等请求响应仓储
   */
  public ApiExecutor(
      ContractRegistry contract,
      SessionService sessions,
      RecordRepository db,
      DomainDispatcher domain,
      IdempotencyRepository idempotency) { // 初始化ApiExecutor，保存依赖或初始数据。
    this.contract = contract;
    this.sessions = sessions;
    this.db = db;
    this.domain = domain;
    this.idempotency = idempotency;
  }

  /**
   * 按操作契约校验请求和查询参数，取得当前用户后调用领域分派器，并处理幂等记录及响应校验封装。
   * <p>事务边界：在 Spring 管理的事务中执行，具体回滚规则以注解和异常类型为准。</p>
   * <p>业务拒绝：IDEMPOTENCY_MISMATCH：相同幂等键不能提交不同请求。</p>
   *
   * @param op OpenAPI operationId，用于定位契约和业务分支
   * @param paths 接口路径参数集合
   * @param body 请求正文或待写入的业务 JSON
   * @param r 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @Transactional
  public ResponseEntity<?> execute(
      String op, Map<String, String> paths, JsonNode body, HttpServletRequest r) { // 按操作契约校验请求和查询参数，取得当前用户后调用领域分派器，并处理幂等记录及响应校验封装。
    if (body == null) body = com.fasterxml.jackson.databind.node.NullNode.instance;
    contract.request(op, body, paths, r);
    ObjectNode query = contract.query(op, r);
    int status = contract.status(op);
    String uid = Set.of("op001", "op002", "op003").contains(op) ? null : sessions.user(r);
    boolean write = !r.getMethod().equals("GET");
    if (uid != null && write) db.lockOwner(uid);
    String key = r.getHeader("Idempotency-Key"), fingerprint = null;
    if (contract.idempotent(op)) {
      if (body.has("requestId"))
        require(body.path("requestId").asText().equals(key), "requestId 必须与 Idempotency-Key 一致");
      if (body.has("eventId"))
        require(body.path("eventId").asText().equals(key), "eventId 必须与 Idempotency-Key 一致");
      fingerprint =
          db.fingerprint(
              obj("paths", new TreeMap<>(paths), "query", query, "body", canonical(body)));
      var old = idempotency.find(uid, op, key);
      if (old.isPresent()) {
        var row = old.get();
        if (row.createdAt().plusSeconds(86400).isAfter(Instant.now())) {
          if (!fingerprint.equals(row.fingerprint()))
            throw new ApiException(409, "IDEMPOTENCY_MISMATCH", "相同幂等键不能提交不同请求");
          return ResponseEntity.status(row.statusCode()).body(parse(row.responseBody()));
        }
        idempotency.delete(uid, op, key);
      }
    }
    JsonNode data =
        switch (op) {
          case "op001" -> {
            r.getSession(true)
                .setAttribute(
                    "loginFailures",
                    r.getSession().getAttribute("loginFailures") == null
                        ? 0
                        : r.getSession().getAttribute("loginFailures"));
            yield obj("token", sessions.csrf(r), "headerName", "X-CSRF-Token");
          }
          case "op003" -> {
            sessions.logout(r);
            yield null;
          }
          default -> domain.execute(op, new DomainContext(uid, paths, query, body));
        };
    if (status == 204) return ResponseEntity.noContent().build();
    ObjectNode result =
        obj("code", "OK", "message", "操作成功", "data", data, "traceId", r.getAttribute("traceId"));
    contract.response(op, result);
    if (contract.idempotent(op))
      idempotency.save(uid, op, key, fingerprint, status, result.toString());
    return ResponseEntity.status(status).body(result);
  }

  /**
   * 递归按字段名排序 JSON 对象并处理数组，形成稳定表示，供请求指纹比较使用。
   *
   * @param n 待规范化的 JSON 节点
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  private JsonNode canonical(JsonNode n) { // 递归按字段名排序 JSON 对象并处理数组，形成稳定表示，供请求指纹比较使用。
    if (n.isObject()) {
      ObjectNode out = obj();
      TreeMap<String, JsonNode> fields = new TreeMap<>();
      n.fields().forEachRemaining(e -> fields.put(e.getKey(), e.getValue()));
      fields.forEach((k, v) -> out.set(k, canonical(v)));
      return out;
    }
    if (n.isArray()) {
      ArrayNode out = arr();
      n.forEach(v -> out.add(canonical(v)));
      return out;
    }
    return n;
  }
}
