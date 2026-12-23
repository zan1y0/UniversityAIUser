package com.kaoyan.ai.web.contract;

import static com.kaoyan.ai.common.util.Jsons.obj;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.NullNode;
import com.kaoyan.ai.model.dispatch.dto.OperationCommand;
import com.kaoyan.ai.service.auth.SessionService;
import com.kaoyan.ai.service.dispatch.OperationExecutionService;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.util.function.Function;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** OpenAPI 与 HTTP 适配器，业务锁、幂等及分派委托业务服务。 */
@Component
public class ApiExecutor {
  private final ContractRegistry contract;
  private final SessionService sessions;
  private final OperationExecutionService operations;

  public ApiExecutor(ContractRegistry contract, SessionService sessions, OperationExecutionService operations) {
    this.contract = contract; this.sessions = sessions; this.operations = operations;
  }

  /** 只读查询直接调用业务服务，复用契约、认证和响应封装。 */
  @Transactional
  public ResponseEntity<?> read(String op, Map<String, String> paths, JsonNode body,
      HttpServletRequest request, Function<JsonNode, ? extends JsonNode> action) {
    contract.request(op, body == null ? NullNode.instance : body, paths, request);
    var query = contract.query(op, request);
    sessions.user(request);
    var response = obj("code", "OK", "message", "操作成功", "data", action.apply(query),
        "traceId", request.getAttribute("traceId"));
    contract.response(op, response);
    return ResponseEntity.status(contract.status(op)).body(response);
  }

  // 身份解析、契约校验与业务执行继续参与同一事务，避免迁移改变原有回滚语义。
  //检查参数，解析登录用户，把请求交给业务执行器
  @Transactional
  public ResponseEntity<?> execute(String op, Map<String, String> paths, JsonNode body,
      HttpServletRequest request) {
    JsonNode input = body == null ? NullNode.instance : body;
    contract.request(op, input, paths, request);
    var query = contract.query(op, request);
    String user = Set.of("op001", "op002", "op003").contains(op) ? null : sessions.user(request);
    Supplier<JsonNode> sessionAction = switch (op) {
      case "op001" -> () -> {
        var session = request.getSession(true);
        session.setAttribute("loginFailures", session.getAttribute("loginFailures") == null
            ? 0 : session.getAttribute("loginFailures"));
        return obj("token", sessions.csrf(request), "headerName", "X-CSRF-Token");
      };
      case "op003" -> () -> { sessions.logout(request); return null; };
      default -> null;
    };
    var command = new OperationCommand(op, user, paths, query, input,
        !request.getMethod().equals("GET"), request.getHeader("Idempotency-Key"),
        contract.idempotent(op), contract.status(op), request.getAttribute("traceId"));
    var result = operations.execute(command, sessionAction, response -> contract.response(op, response));
    return result.status() == 204 ? ResponseEntity.noContent().build()
        : ResponseEntity.status(result.status()).body(result.body());
  }
}
