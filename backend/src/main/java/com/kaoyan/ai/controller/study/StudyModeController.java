/**
 * 文件说明：学习督促 HTTP 接口入口，查询和保存学习模式，读取督促状态并处理任务动作。
 */
package com.kaoyan.ai.controller.study;

import static com.kaoyan.ai.common.util.Jsons.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.NullNode;
import com.kaoyan.ai.web.contract.ContractRegistry;
import com.kaoyan.ai.service.auth.SessionService;
import com.kaoyan.ai.service.study.StudySupervisionService;
import jakarta.servlet.http.HttpServletRequest;
import java.time.LocalDate;
import java.util.Map;
import org.springframework.web.bind.annotation.*;

/**
 * 学习督促 HTTP 接口入口，查询和保存学习模式，读取督促状态并处理任务动作。
 * <p>职责边界：接收和绑定 HTTP 参数，读取当前请求身份并调用业务服务；数据持久化和核心业务规则由下层服务处理。</p>
 * <p>接口范围：{@code GET /api/v1/study-mode}；{@code PUT /api/v1/study-mode}；{@code GET /api/v1/study-supervision}；{@code PUT /api/v1/study-supervision/tasks/{taskId}}。</p>
 * <p>主要协作依赖：{@code SessionService sessions}；{@code StudySupervisionService study}；{@code ContractRegistry contract}。</p>
 */
@RestController
@RequestMapping("/api/v1")
public class StudyModeController {
  private final SessionService sessions;
  private final StudySupervisionService study;
  private final ContractRegistry contract;

  /**
   * 创建StudyModeController实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
   *
   * @param sessions 请求身份和会话辅助服务
   * @param study 学习督促业务服务
   * @param contract OpenAPI 契约注册及校验组件
   */
  public StudyModeController(SessionService sessions, StudySupervisionService study, ContractRegistry contract) { // 初始化StudyModeController，保存依赖或初始数据。
    this.sessions = sessions;
    this.study = study;
    this.contract = contract;
  }

  /**
   * 按对应 OpenAPI 操作校验请求数据，确保字段类型与约束符合接口约定。
   *
   * @param op OpenAPI operationId，用于定位契约和业务分支
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @param body 请求正文或待写入的业务 JSON
   * @param path 请求路径或资源路径
   */
  private void validate(String op, HttpServletRequest request, JsonNode body, Map<String, String> path) { // 按对应 OpenAPI 操作校验请求数据，确保字段类型与约束符合接口约定。
    contract.request(op, body, path, request);
    contract.query(op, request);
  }

  /**
   * 校验业务结果并封装统一 HTTP 响应，补充操作状态和请求追踪标识。
   *
   * @param op OpenAPI operationId，用于定位契约和业务分支
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @param data 当前流程的业务数据
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  private JsonNode result(String op, HttpServletRequest request, JsonNode data) { // 校验业务结果并封装统一 HTTP 响应，补充操作状态和请求追踪标识。
    var value = obj("code", "OK", "message", "操作成功", "traceId", request.getAttribute("traceId"), "data", data);
    contract.response(op, value);
    return value;
  }

  /**
   * 读取督学模式；提取当前请求参数并委托对应业务服务，返回约定的接口响应。
   * <p>HTTP 接口：{@code GET /api/v1/study-mode}；操作标识：{@code op097}。</p>
   * <p>契约说明：读取当前学生的数字人模式；未设置时返回 GENTLE。</p>
   * <p>响应约定：200 读取督学模式成功；400 业务错误；401 业务错误；403 业务错误；404 业务错误；409 业务错误；422 业务错误；500 业务错误。</p>
   *
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  @GetMapping("/study-mode")
  public JsonNode mode(HttpServletRequest request) { // 读取督学模式。
    validate("op097", request, NullNode.instance, Map.of());
    return result("op097", request, study.settings(sessions.user(request)));
  }

  /**
   * 保存督学模式；提取当前请求参数并委托对应业务服务，返回约定的接口响应。
   * <p>HTTP 接口：{@code PUT /api/v1/study-mode}；操作标识：{@code op098}。</p>
   * <p>契约说明：更新当前学生的数字人模式，不重置任务进度、打卡或计时。</p>
   * <p>请求参数：header X-CSRF-Token（必填）。</p>
   * <p>请求正文：application/json，模型 StudyModeSetting。</p>
   * <p>响应约定：200 保存督学模式成功；400 业务错误；401 业务错误；403 业务错误；404 业务错误；409 业务错误；422 业务错误；500 业务错误。</p>
   *
   * @param body 请求正文或待写入的业务 JSON
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  @PutMapping("/study-mode")
  public JsonNode save(@RequestBody JsonNode body, HttpServletRequest request) { // 保存督学模式。
    validate("op098", request, body, Map.of());
    return result("op098", request, study.saveMode(sessions.user(request), body.path("mode").asText()));
  }

  /**
   * 读取数字人督学状态；提取当前请求参数并委托对应业务服务，返回约定的接口响应。
   * <p>HTTP 接口：{@code GET /api/v1/study-supervision}；操作标识：{@code op099}。</p>
   * <p>契约说明：日期只筛选任务管理列表；提醒、反馈与专注计时来自当前生效计划。默认按北京时间今天查询。</p>
   * <p>请求参数：query date（可选）。</p>
   * <p>响应约定：200 读取数字人督学状态成功；400 业务错误；401 业务错误；403 业务错误；404 业务错误；409 业务错误；422 业务错误；500 业务错误。</p>
   *
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  @GetMapping("/study-supervision")
  public JsonNode state(HttpServletRequest request) { // 读取数字人督学状态。
    String date = contract.query("op099", request).path("date").asText("");
    return result("op099", request, study.state(sessions.user(request), date.isEmpty() ? today() : LocalDate.parse(date)));
  }

  /**
   * 执行数字人督学操作；提取当前请求参数并委托对应业务服务，返回约定的接口响应。
   * <p>HTTP 接口：{@code PUT /api/v1/study-supervision/tasks/{taskId}}；操作标识：{@code op100}。</p>
   * <p>契约说明：开始、继续、结束计时、完成、保存开始时间或确认本轮提醒。仅可操作当前学生生效计划下的待办任务。</p>
   * <p>请求参数：path taskId（必填）；header X-CSRF-Token（必填）。</p>
   * <p>请求正文：application/json，模型 StudySupervisionTaskAction。</p>
   * <p>响应约定：200 执行数字人督学操作成功；400 业务错误；401 业务错误；403 业务错误；404 业务错误；409 业务错误；422 业务错误；500 业务错误。</p>
   *
   * @param taskId 计划或教学任务 ID
   * @param body 请求正文或待写入的业务 JSON
   * @param request 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  @PutMapping("/study-supervision/tasks/{taskId}")
  public JsonNode act(@PathVariable String taskId, @RequestBody JsonNode body, HttpServletRequest request) { // 执行数字人督学操作。
    validate("op100", request, body, Map.of("taskId", taskId));
    return result("op100", request, study.act(sessions.user(request), taskId, body));
  }
}
