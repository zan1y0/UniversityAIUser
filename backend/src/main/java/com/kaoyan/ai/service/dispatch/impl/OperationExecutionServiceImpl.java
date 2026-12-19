package com.kaoyan.ai.service.dispatch.impl;

import static com.kaoyan.ai.common.util.Jsons.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.kaoyan.ai.common.exception.ApiException;
import com.kaoyan.ai.model.dispatch.dto.OperationCommand;
import com.kaoyan.ai.model.dispatch.dto.OperationResult;
import com.kaoyan.ai.repository.idempotency.IdempotencyRepository;
import com.kaoyan.ai.repository.record.RecordRepository;
import com.kaoyan.ai.service.dispatch.DomainContext;
import com.kaoyan.ai.service.dispatch.DomainDispatcher;
import com.kaoyan.ai.service.dispatch.OperationExecutionService;
import java.time.Instant;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 业务分派及幂等持久化，保留原执行器的锁顺序、校验与回滚边界。 */
//业务执行器
@Service
public class OperationExecutionServiceImpl implements OperationExecutionService {
  private final RecordRepository db;
  private final DomainDispatcher domain;
  private final IdempotencyRepository idempotency;

  public OperationExecutionServiceImpl(RecordRepository db, DomainDispatcher domain,
      IdempotencyRepository idempotency) {
    this.db = db; this.domain = domain; this.idempotency = idempotency;
  }

  @Override
  @Transactional
  public OperationResult execute(OperationCommand command, Supplier<JsonNode> sessionAction,
      Consumer<JsonNode> responseValidator) {
    String op = command.operation(), uid = command.user();
    var paths = command.paths();
    var query = command.query();
    var body = command.body();
    int status = command.status();
    boolean write = command.write();
    if (uid != null && write) db.lockOwner(uid);
    String key = command.key(), fingerprint = null;
    if (command.idempotent()) {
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
          return new OperationResult(row.statusCode(), parse(row.responseBody()));
        }
        idempotency.delete(uid, op, key);
      }
    }
    JsonNode data = sessionAction != null ? sessionAction.get()
        : domain.execute(op, new DomainContext(uid, paths, query, body));
    if (status == 204) return new OperationResult(204, null);
    ObjectNode result =
        obj("code", "OK", "message", "操作成功", "data", data, "traceId", command.traceId());
    responseValidator.accept(result);
    if (command.idempotent())
      idempotency.save(uid, op, key, fingerprint, status, result.toString());
    return new OperationResult(status, result);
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
