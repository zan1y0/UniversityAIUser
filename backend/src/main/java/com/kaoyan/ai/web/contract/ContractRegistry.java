/**
 * 文件说明：加载 OpenAPI 契约，提供操作和模型定义，并校验请求及响应的字段、类型和约束。
 */
package com.kaoyan.ai.web.contract;

import static com.kaoyan.ai.common.util.Jsons.*;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.kaoyan.ai.common.exception.ApiException;
import com.networknt.schema.*;
import jakarta.servlet.http.HttpServletRequest;
import java.util.*;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/**
 * OpenAPI 3.1 是字段、枚举、请求与返回格式的唯一来源。
 * 加载 OpenAPI 契约，提供操作和模型定义，并校验请求及响应的字段、类型和约束。
 * <p>主要协作依赖：{@code JsonNode document}；{@code Map<String, JsonNode> operations}；{@code Map<String, JsonSchema> schemas}；{@code Map<String, JsonSchema> compiled}；{@code JsonSchemaFactory factory}。</p>
 */
@Component
public class ContractRegistry {
  private final JsonNode document;
  private final Map<String, JsonNode> operations = new HashMap<>();
  private final Map<String, JsonSchema> schemas = new java.util.concurrent.ConcurrentHashMap<>();
  private final Map<String, JsonSchema> compiled = new java.util.concurrent.ConcurrentHashMap<>();
  private final JsonSchemaFactory factory =
      JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012);
  private static final String COMPONENT_REF = "#/components/schemas/";

  /**
   * 创建ContractRegistry实例，完成默认初始化；工具类的私有构造用于限制外部实例化。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  public ContractRegistry() throws Exception { // 初始化ContractRegistry，保存依赖或初始数据。
    document = MAPPER.readTree(new ClassPathResource("contract/openapi.json").getInputStream());
    document
        .path("paths")
        .fields()
        .forEachRemaining(
            p ->
                p.getValue()
                    .fields()
                    .forEachRemaining(
                        o ->
                            operations.put(
                                o.getValue().path("operationId").asText(), o.getValue())));
  }

  /**
   * 按 operationId 取得 OpenAPI 操作定义，供请求执行器查阅参数和响应契约。
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  public JsonNode operation(String id) { // 按 operationId 取得 OpenAPI 操作定义，供请求执行器查阅参数和响应契约。
    return operations.get(id);
  }

  /**
   * 取得命名 Schema 并展开引用，供模型或业务校验使用。
   *
   * @param name 当前操作使用的字段名、模型名或展示名称
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  public JsonNode schema(String name) { // 取得命名 Schema 并展开引用，供模型或业务校验使用。
    return expand(document.path("components").path("schemas").path(name));
  }

  /**
   * 递归展开 JSON Schema 的引用和子节点，得到可以直接使用的模型结构。
   *
   * @param node 待解析的 JSON 节点或知识点
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  private JsonNode expand(JsonNode node) { // 递归展开 JSON Schema 的引用和子节点，得到可以直接使用的模型结构。
    if (node.isObject()) {
      if (node.has("$ref")) return expand(document.at(node.path("$ref").asText().substring(1)));
      ObjectNode result = obj();
      node.fields().forEachRemaining(e -> result.set(e.getKey(), expand(e.getValue())));
      return result;
    }
    if (node.isArray()) {
      ArrayNode result = arr();
      node.forEach(e -> result.add(expand(e)));
      return result;
    }
    return node;
  }

  /**
   * 根据操作定义选择成功响应状态码，供统一 HTTP 响应使用。
   *
   * @param op OpenAPI operationId，用于定位契约和业务分支
   * @return 本方法计算、读取或保存后返回的数值；单位和含义见方法说明
   */
  public int status(String op) { // 根据操作定义选择成功响应状态码，供统一 HTTP 响应使用。
    return Integer.parseInt(operation(op).path("responses").fieldNames().next());
  }

  /**
   * 编译并复用 JSON Schema 校验器，减少重复编译开销。
   *
   * @param schema 待执行校验的 Schema 定义
   * @return 处理得到的 {@code JsonSchema} 对象，供调用链后续步骤使用
   */
  private JsonSchema compile(JsonNode schema) { // 编译并复用 JSON Schema 校验器，减少重复编译开销。
    return compiled.computeIfAbsent(
        schema.toString(),
        key -> {
          ObjectNode definitions = obj();
          ObjectNode standard = obj("$schema", "https://json-schema.org/draft/2020-12/schema");
          standard.set("$defs", definitions);
          schema.fields().forEachRemaining(e -> standard.set(e.getKey(), e.getValue().deepCopy()));
          // An operation only needs the reachable component schemas. Including every model
          // in every compiled validator retains hundreds of unrelated definitions per request.
          normalizeSchema(standard, definitions, new HashSet<>());
          SchemaValidatorsConfig cfg = new SchemaValidatorsConfig();
          cfg.setFormatAssertionsEnabled(true);
          return factory.getSchema(standard, cfg);
        });
  }

  /**
   * 递归移除不属于实际数据约束的 OpenAPI 注解，准备校验或模型调用使用的 Schema。
   *
   * @param n 待规范化的 JSON 节点
   */
  private void normalizeSchema(JsonNode n, ObjectNode definitions, Set<String> visited) {
    if (n.isObject()) {
      ObjectNode object = (ObjectNode) n;
      object.remove("discriminator");
      String reference = object.path("$ref").asText();
      if (reference.startsWith(COMPONENT_REF)) {
        String name = reference.substring(COMPONENT_REF.length());
        object.put("$ref", "#/$defs/" + name);
        if (visited.add(name)) {
          JsonNode component = document.at(reference.substring(1));
          if (component.isMissingNode()) throw new IllegalStateException("Unknown schema: " + reference);
          JsonNode copy = component.deepCopy();
          definitions.set(name, copy);
          normalizeSchema(copy, definitions, visited);
        }
      }
      object.fields().forEachRemaining(e -> {
        if (e.getValue() != definitions) normalizeSchema(e.getValue(), definitions, visited);
      });
    } else if (n.isArray()) n.forEach(item -> normalizeSchema(item, definitions, visited));
  }

  /**
   * 依据给定 Schema 检查 JSON 数据，失败时按调用场景抛出指定状态的契约错误。
   *
   * @param schema 待执行校验的 Schema 定义
   * @param value 待校验、转换或保存的值
   * @param status HTTP 状态码或业务状态值，具体类型见签名
   */
  public void validate(JsonNode schema, JsonNode value, int status) { // 依据给定 Schema 检查 JSON 数据，失败时按调用场景抛出指定状态的契约错误。
    Set<ValidationMessage> errors = compile(schema).validate(value);
    if (!errors.isEmpty())
      throw new ApiException(
          status,
          status == 500 ? "INTERNAL_ERROR" : "INVALID_REQUEST",
          "数据不符合接口约定：" + errors.iterator().next().getMessage());
  }

  /**
   * 按命名业务模型校验结构化数据，供模型结果等响应数据检查使用。
   *
   * @param name 当前操作使用的字段名、模型名或展示名称
   * @param value 待校验、转换或保存的值
   */
  public void model(String name, JsonNode value) { // 按命名业务模型校验结构化数据，供模型结果等响应数据检查使用。
    JsonSchema schema =
        schemas.computeIfAbsent(name, k -> compile(obj("$ref", "#/components/schemas/" + k)));
    var errors = schema.validate(value);
    if (!errors.isEmpty())
      throw new ApiException(
          500, "INTERNAL_ERROR", "结果格式异常：" + name + " " + errors.iterator().next().getMessage());
  }

  /**
   * 根据操作参数定义读取并转换 HTTP 查询参数，校验类型与约束后返回 JSON。
   * <p>业务拒绝：INVALID_REQUEST：缺少查询参数：；INVALID_REQUEST：查询参数不能重复：；INVALID_REQUEST：查询参数类型错误：；INVALID_REQUEST：未知查询参数：。</p>
   *
   * @param op OpenAPI operationId，用于定位契约和业务分支
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  public ObjectNode query(String op, HttpServletRequest request) { // 根据操作参数定义读取并转换 HTTP 查询参数，校验类型与约束后返回 JSON。
    ObjectNode q = obj();
    Set<String> allowed = new HashSet<>();
    for (JsonNode param : operation(op).path("parameters")) {
      if (!param.path("in").asText().equals("query")) continue;
      String name = param.path("name").asText();
      allowed.add(name);
      String raw = request.getParameter(name);
      if (raw == null) {
        if (param.path("required").asBoolean())
          throw new ApiException(400, "INVALID_REQUEST", "缺少查询参数：" + name);
        continue;
      }
      if (request.getParameterValues(name).length != 1)
        throw new ApiException(400, "INVALID_REQUEST", "查询参数不能重复：" + name);
      JsonNode schema = param.path("schema");
      JsonNode value;
      try {
        value =
            switch (schema.path("type").asText()) {
              case "integer" -> MAPPER.valueToTree(Long.parseLong(raw));
              case "number" -> MAPPER.valueToTree(Double.parseDouble(raw));
              case "boolean" -> {
                if (!raw.equals("true") && !raw.equals("false"))
                  throw new IllegalArgumentException();
                yield MAPPER.valueToTree(Boolean.parseBoolean(raw));
              }
              case "array" -> MAPPER.valueToTree(raw.split(",", -1));
              default -> MAPPER.valueToTree(raw);
            };
      } catch (Exception e) {
        throw new ApiException(400, "INVALID_REQUEST", "查询参数类型错误：" + name);
      }
      validate(schema, value, 400);
      q.set(name, value);
    }
    for (String k : request.getParameterMap().keySet())
      if (!allowed.contains(k)) throw new ApiException(400, "INVALID_REQUEST", "未知查询参数：" + k);
    return q;
  }

  /**
   * 校验操作路径参数和请求正文，确保输入满足 OpenAPI 契约。
   * <p>业务拒绝：INVALID_REQUEST：缺少参数：；INVALID_REQUEST：此接口不接受请求体。</p>
   *
   * @param op OpenAPI operationId，用于定位契约和业务分支
   * @param body 请求正文或待写入的业务 JSON
   * @param paths 接口路径参数集合
   * @param r 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   */
  public void request(String op, JsonNode body, Map<String, String> paths, HttpServletRequest r) { // 校验操作路径参数和请求正文，确保输入满足 OpenAPI 契约。
    JsonNode o = operation(op);
    for (JsonNode p : o.path("parameters")) {
      String in = p.path("in").asText(), k = p.path("name").asText();
      String v = in.equals("path") ? paths.get(k) : in.equals("header") ? r.getHeader(k) : null;
      if (in.equals("query")) continue;
      if (v == null) {
        if (p.path("required").asBoolean())
          throw new ApiException(400, "INVALID_REQUEST", "缺少参数：" + k);
      } else validate(p.path("schema"), MAPPER.valueToTree(v), 400);
    }
    JsonNode content = o.path("requestBody").path("content");
    if (content.has("application/json"))
      validate(content.path("application/json").path("schema"), body, 400);
    else if (!body.isMissingNode() && !body.isNull() && !body.isEmpty())
      throw new ApiException(400, "INVALID_REQUEST", "此接口不接受请求体");
  }

  /**
   * 判断指定操作是否要求幂等键，供执行器选择重复请求处理流程。
   *
   * @param op OpenAPI operationId，用于定位契约和业务分支
   * @return 对应检查是否满足；true 表示满足，false 表示不满足
   */
  public boolean idempotent(String op) { // 判断指定操作是否要求幂等键，供执行器选择重复请求处理流程。
    for (JsonNode p : operation(op).path("parameters"))
      if (p.path("name").asText().equals("Idempotency-Key")) return true;
    return false;
  }

  /**
   * 依据操作的成功响应模型校验业务返回值，防止输出结构偏离契约。
   *
   * @param op OpenAPI operationId，用于定位契约和业务分支
   * @param envelope 包含状态、追踪标识和业务数据的响应封装
   */
  public void response(String op, JsonNode envelope) { // 依据操作的成功响应模型校验业务返回值，防止输出结构偏离契约。
    JsonNode schema =
        operation(op)
            .path("responses")
            .path(Integer.toString(status(op)))
            .path("content")
            .path("application/json")
            .path("schema");
    if (!schema.isMissingNode()) validate(schema, envelope, 500);
  }
}
