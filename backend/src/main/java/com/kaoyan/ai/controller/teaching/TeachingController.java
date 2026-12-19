/**
 * 文件说明：师生教学 HTTP 接口入口，处理指导关系、班级、任务发布、作业提交、附件和批改请求。
 */
package com.kaoyan.ai.controller.teaching;

import static com.kaoyan.ai.common.util.Jsons.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.kaoyan.ai.web.contract.ContractRegistry;
import com.kaoyan.ai.common.exception.ApiException;
import com.kaoyan.ai.infrastructure.storage.StorageDownload;
import com.kaoyan.ai.service.auth.SessionService;
import com.kaoyan.ai.service.teaching.TeachingService;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

/**
 * 师生教学 HTTP 接口入口，处理指导关系、班级、任务发布、作业提交、附件和批改请求。
 * <p>职责边界：接收和绑定 HTTP 参数，读取当前请求身份并调用业务服务；数据持久化和核心业务规则由下层服务处理。</p>
 * <p>接口范围：{@code GET /api/v1/teacher/students}；{@code GET /api/v1/teacher/students/{id}/summary}；{@code GET /api/v1/teacher/tasks}；{@code POST /api/v1/teacher/tasks}；{@code PATCH /api/v1/teacher/tasks/{id}/cancel}；{@code GET /api/v1/teaching/teachers}；{@code POST /api/v1/teaching/teachers/{id}}；{@code DELETE /api/v1/teaching/teachers/{id}}；{@code GET /api/v1/teaching/tasks}；{@code PATCH /api/v1/teaching/tasks/{id}/complete}；{@code GET /api/v1/teacher/classes}；{@code POST /api/v1/teacher/classes}；{@code GET /api/v1/teaching/classes}；{@code POST /api/v1/teaching/classes/join}；{@code POST /api/v1/teaching/tasks/{id}/submission}；{@code PATCH /api/v1/teacher/tasks/{id}/grade}；{@code DELETE /api/v1/teaching/classes/{id}}；{@code POST /api/v1/teacher/classes/{id}/tasks}；{@code GET /api/v1/teacher/classes/{id}/students}；{@code POST /api/v1/teacher/tasks/publish}；{@code POST /api/v1/teaching/tasks/{id}/submission/attachment}；{@code GET /api/v1/teaching/tasks/{id}/submission/attachment}；{@code GET /api/v1/teacher/tasks/{id}/submission/attachment}；{@code GET /api/v1/teaching/tasks/{id}/attachments/{attachmentId}}。</p>
 * <p>主要协作依赖：{@code TeachingService teaching}；{@code SessionService sessions}；{@code ContractRegistry contract}。</p>
 */
@RestController
public class TeachingController {
  private final TeachingService teaching;
  private final SessionService sessions;
  private final ContractRegistry contract;
  private final StorageDownload downloads;
  /**
   * 创建TeachingController实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
   *
   * @param teaching 师生教学业务服务
   * @param sessions 请求身份和会话辅助服务
   * @param contract OpenAPI 契约注册及校验组件
   * @param downloads 下载响应构造器，教学附件与文件下载共用同一套 Range 语义
   */
  public TeachingController(TeachingService teaching,SessionService sessions,ContractRegistry contract,
      StorageDownload downloads) { // 初始化TeachingController，保存依赖或初始数据。
    this.teaching=teaching;this.sessions=sessions;this.contract=contract;this.downloads=downloads;
  }
  /**
   * 按对应 OpenAPI 操作校验请求数据，确保字段类型与约束符合接口约定。
   *
   * @param op OpenAPI operationId，用于定位契约和业务分支
   * @param body 请求正文或待写入的业务 JSON
   * @param path 请求路径或资源路径
   * @param r 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   */
  private String validate(String op,JsonNode body,Map<String,String> path,HttpServletRequest r) { // 按对应 OpenAPI 操作校验请求数据，确保字段类型与约束符合接口约定。
    contract.request(op,body==null?com.fasterxml.jackson.databind.node.NullNode.instance:body,path,r);
    contract.query(op,r);return sessions.user(r);
  }
  /**
   * 校验业务结果并封装统一 HTTP 响应，补充操作状态和请求追踪标识。
   *
   * @param op OpenAPI operationId，用于定位契约和业务分支
   * @param data 当前流程的业务数据
   * @param r 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  private ResponseEntity<?> result(String op,JsonNode data,HttpServletRequest r) { // 校验业务结果并封装统一 HTTP 响应，补充操作状态和请求追踪标识。
    var result=obj("code","OK","message","操作成功","data",data,"traceId",r.getAttribute("traceId"));
    contract.response(op,result);return ResponseEntity.status(contract.status(op)).body(result);
  }
  /**
   * 查询指导学生；提取当前请求参数并委托对应业务服务，返回约定的接口响应。
   * <p>HTTP 接口：{@code GET /api/v1/teacher/students}；操作标识：{@code op087}。</p>
   * <p>契约说明：校验当前角色权限及有效指导关系；不返回学生私人对话或附件。</p>
   * <p>响应约定：200 查询指导学生成功；400 业务错误；401 业务错误；403 业务错误；404 业务错误；409 业务错误；422 业务错误；500 业务错误。</p>
   *
   * @param r 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @GetMapping("/api/v1/teacher/students")
  public ResponseEntity<?> students(HttpServletRequest r) { // 查询指导学生。
    String user=validate("op087",null,Map.of(),r);return result("op087",teaching.students(user),r);
  }
  /**
   * 读取授权学习概况；提取当前请求参数并委托对应业务服务，返回约定的接口响应。
   * <p>HTTP 接口：{@code GET /api/v1/teacher/students/{id}/summary}；操作标识：{@code op088}。</p>
   * <p>契约说明：校验当前角色权限及有效指导关系；不返回学生私人对话或附件。</p>
   * <p>请求参数：path id（必填）。</p>
   * <p>响应约定：200 读取授权学习概况成功；400 业务错误；401 业务错误；403 业务错误；404 业务错误；409 业务错误；422 业务错误；500 业务错误。</p>
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param r 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @GetMapping("/api/v1/teacher/students/{id}/summary")
  public ResponseEntity<?> summary(@PathVariable String id,HttpServletRequest r) { // 读取授权学习概况。
    String user=validate("op088",null,Map.of("id",id),r);return result("op088",teaching.summary(user,id),r);
  }
  /**
   * 老师查询教学任务；提取当前请求参数并委托对应业务服务，返回约定的接口响应。
   * <p>HTTP 接口：{@code GET /api/v1/teacher/tasks}；操作标识：{@code op089}。</p>
   * <p>契约说明：校验当前角色权限及有效指导关系；不返回学生私人对话或附件。</p>
   * <p>响应约定：200 老师查询教学任务成功；400 业务错误；401 业务错误；403 业务错误；404 业务错误；409 业务错误；422 业务错误；500 业务错误。</p>
   *
   * @param r 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @GetMapping("/api/v1/teacher/tasks")
  public ResponseEntity<?> teacherTasks(HttpServletRequest r) { // 老师查询教学任务。
    String user=validate("op089",null,Map.of(),r);return result("op089",teaching.teacherTasks(user),r);
  }
  /**
   * 老师布置教学任务；提取当前请求参数并委托对应业务服务，返回约定的接口响应。
   * <p>HTTP 接口：{@code POST /api/v1/teacher/tasks}；操作标识：{@code op090}。</p>
   * <p>契约说明：校验当前角色权限及有效指导关系；不返回学生私人对话或附件。</p>
   * <p>请求参数：header X-CSRF-Token（必填）。</p>
   * <p>请求正文：application/json，模型 TeachingTaskInput。</p>
   * <p>响应约定：201 老师布置教学任务成功；400 业务错误；401 业务错误；403 业务错误；404 业务错误；409 业务错误；422 业务错误；500 业务错误。</p>
   *
   * @param body 请求正文或待写入的业务 JSON
   * @param r 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @PostMapping("/api/v1/teacher/tasks")
  public ResponseEntity<?> create(@RequestBody JsonNode body,HttpServletRequest r) { // 老师布置教学任务。
    String user=validate("op090",body,Map.of(),r);return result("op090",teaching.create(user,body),r);
  }
  /**
   * 老师取消自己的任务；提取当前请求参数并委托对应业务服务，返回约定的接口响应。
   * <p>HTTP 接口：{@code PATCH /api/v1/teacher/tasks/{id}/cancel}；操作标识：{@code op091}。</p>
   * <p>契约说明：校验当前角色权限及有效指导关系；不返回学生私人对话或附件。</p>
   * <p>请求参数：path id（必填）；header X-CSRF-Token（必填）。</p>
   * <p>请求正文：application/json，模型 TeachingVersionInput。</p>
   * <p>响应约定：200 老师取消自己的任务成功；400 业务错误；401 业务错误；403 业务错误；404 业务错误；409 业务错误；422 业务错误；500 业务错误。</p>
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param body 请求正文或待写入的业务 JSON
   * @param r 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @PatchMapping("/api/v1/teacher/tasks/{id}/cancel")
  public ResponseEntity<?> cancel(@PathVariable String id,@RequestBody JsonNode body,HttpServletRequest r) { // 老师取消自己的任务。
    String user=validate("op091",body,Map.of("id",id),r);return result("op091",teaching.cancel(user,id,body.path("version").asInt()),r);
  }
  /**
   * 学生查询指导老师；提取当前请求参数并委托对应业务服务，返回约定的接口响应。
   * <p>HTTP 接口：{@code GET /api/v1/teaching/teachers}；操作标识：{@code op092}。</p>
   * <p>契约说明：校验当前角色权限及有效指导关系；不返回学生私人对话或附件。</p>
   * <p>响应约定：200 学生查询指导老师成功；400 业务错误；401 业务错误；403 业务错误；404 业务错误；409 业务错误；422 业务错误；500 业务错误。</p>
   *
   * @param r 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @GetMapping("/api/v1/teaching/teachers")
  public ResponseEntity<?> teachers(HttpServletRequest r) { // 学生查询指导老师。
    String user=validate("op092",null,Map.of(),r);return result("op092",teaching.teachers(user),r);
  }
  /**
   * 学生授权指导关系；提取当前请求参数并委托对应业务服务，返回约定的接口响应。
   * <p>HTTP 接口：{@code POST /api/v1/teaching/teachers/{id}}；操作标识：{@code op093}。</p>
   * <p>契约说明：校验当前角色权限及有效指导关系；不返回学生私人对话或附件。</p>
   * <p>请求参数：path id（必填）；header X-CSRF-Token（必填）。</p>
   * <p>响应约定：200 学生授权指导关系成功；400 业务错误；401 业务错误；403 业务错误；404 业务错误；409 业务错误；422 业务错误；500 业务错误。</p>
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param r 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @PostMapping("/api/v1/teaching/teachers/{id}")
  public ResponseEntity<?> connect(@PathVariable String id,HttpServletRequest r) { // 学生授权指导关系。
    String user=validate("op093",null,Map.of("id",id),r);return result("op093",teaching.connect(user,id,true),r);
  }
  /**
   * 学生撤销指导关系；提取当前请求参数并委托对应业务服务，返回约定的接口响应。
   * <p>HTTP 接口：{@code DELETE /api/v1/teaching/teachers/{id}}；操作标识：{@code op094}。</p>
   * <p>契约说明：校验当前角色权限及有效指导关系；不返回学生私人对话或附件。</p>
   * <p>请求参数：path id（必填）；header X-CSRF-Token（必填）。</p>
   * <p>响应约定：200 学生撤销指导关系成功；400 业务错误；401 业务错误；403 业务错误；404 业务错误；409 业务错误；422 业务错误；500 业务错误。</p>
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param r 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @DeleteMapping("/api/v1/teaching/teachers/{id}")
  public ResponseEntity<?> disconnect(@PathVariable String id,HttpServletRequest r) { // 学生撤销指导关系。
    String user=validate("op094",null,Map.of("id",id),r);return result("op094",teaching.connect(user,id,false),r);
  }
  /**
   * 学生查询自己的任务；提取当前请求参数并委托对应业务服务，返回约定的接口响应。
   * <p>HTTP 接口：{@code GET /api/v1/teaching/tasks}；操作标识：{@code op095}。</p>
   * <p>契约说明：校验当前角色权限及有效指导关系；不返回学生私人对话或附件。</p>
   * <p>响应约定：200 学生查询自己的任务成功；400 业务错误；401 业务错误；403 业务错误；404 业务错误；409 业务错误；422 业务错误；500 业务错误。</p>
   *
   * @param r 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @GetMapping("/api/v1/teaching/tasks")
  public ResponseEntity<?> studentTasks(HttpServletRequest r) { // 学生查询自己的任务。
    String user=validate("op095",null,Map.of(),r);return result("op095",teaching.studentTasks(user),r);
  }
  @GetMapping("/api/v1/teaching/tasks/{id}")
  public ResponseEntity<?> studentTask(@PathVariable String id, HttpServletRequest r) {
    String user = validate("teachingTaskDetail", null, Map.of("id", id), r);
    return result("teachingTaskDetail", teaching.studentTask(user, id), r);
  }

  /**
   * 学生完成自己的任务；提取当前请求参数并委托对应业务服务，返回约定的接口响应。
   * <p>HTTP 接口：{@code PATCH /api/v1/teaching/tasks/{id}/complete}；操作标识：{@code op096}。</p>
   * <p>契约说明：校验当前角色权限及有效指导关系；不返回学生私人对话或附件。</p>
   * <p>请求参数：path id（必填）；header X-CSRF-Token（必填）。</p>
   * <p>请求正文：application/json，模型 TeachingVersionInput。</p>
   * <p>响应约定：200 学生完成自己的任务成功；400 业务错误；401 业务错误；403 业务错误；404 业务错误；409 业务错误；422 业务错误；500 业务错误。</p>
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param body 请求正文或待写入的业务 JSON
   * @param r 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @PatchMapping("/api/v1/teaching/tasks/{id}/complete")
  public ResponseEntity<?> complete(@PathVariable String id,@RequestBody JsonNode body,HttpServletRequest r) { // 学生完成自己的任务。
    String user=validate("op096",body,Map.of("id",id),r);return result("op096",teaching.complete(user,id,body.path("version").asInt()),r);
  }

  /**
   * 查询自己的班级；提取当前请求参数并委托对应业务服务，返回约定的接口响应。
   * <p>HTTP 接口：{@code GET /api/v1/teacher/classes}；操作标识：{@code op101}。</p>
   * <p>契约说明：查询自己的班级，校验角色权限和资源归属。</p>
   * <p>响应约定：200 查询自己的班级成功；400 业务错误；401 业务错误；403 业务错误；404 业务错误；409 业务错误；422 业务错误；500 业务错误。</p>
   *
   * @param r 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @GetMapping("/api/v1/teacher/classes")
  public ResponseEntity<?> teacherClasses(HttpServletRequest r) { // 查询自己的班级。
    String user = validate("op101", null, Map.of(), r);
    return result("op101", teaching.teacherClasses(user), r);
  }

  /**
   * 创建班级；提取当前请求参数并委托对应业务服务，返回约定的接口响应。
   * <p>HTTP 接口：{@code POST /api/v1/teacher/classes}；操作标识：{@code op102}。</p>
   * <p>契约说明：创建班级，校验角色权限和资源归属。</p>
   * <p>请求参数：header X-CSRF-Token（必填）。</p>
   * <p>请求正文：application/json，模型 TeachingClassInput。</p>
   * <p>响应约定：201 创建班级成功；400 业务错误；401 业务错误；403 业务错误；404 业务错误；409 业务错误；422 业务错误；500 业务错误。</p>
   *
   * @param body 请求正文或待写入的业务 JSON
   * @param r 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @PostMapping("/api/v1/teacher/classes")
  public ResponseEntity<?> createClass(@RequestBody JsonNode body, HttpServletRequest r) { // 创建班级。
    String user = validate("op102", body, Map.of(), r);
    return result("op102", teaching.createClass(user, body), r);
  }

  /**
   * 查询已加入班级；提取当前请求参数并委托对应业务服务，返回约定的接口响应。
   * <p>HTTP 接口：{@code GET /api/v1/teaching/classes}；操作标识：{@code op103}。</p>
   * <p>契约说明：查询已加入班级，校验角色权限和资源归属。</p>
   * <p>响应约定：200 查询已加入班级成功；400 业务错误；401 业务错误；403 业务错误；404 业务错误；409 业务错误；422 业务错误；500 业务错误。</p>
   *
   * @param r 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @GetMapping("/api/v1/teaching/classes")
  public ResponseEntity<?> studentClasses(HttpServletRequest r) { // 查询已加入班级。
    String user = validate("op103", null, Map.of(), r);
    return result("op103", teaching.studentClasses(user), r);
  }

  /**
   * 按班级编号加入；提取当前请求参数并委托对应业务服务，返回约定的接口响应。
   * <p>HTTP 接口：{@code POST /api/v1/teaching/classes/join}；操作标识：{@code op104}。</p>
   * <p>契约说明：按班级编号加入，校验角色权限和资源归属。</p>
   * <p>请求参数：header X-CSRF-Token（必填）。</p>
   * <p>请求正文：application/json，模型 TeachingClassJoinInput。</p>
   * <p>响应约定：200 按班级编号加入成功；400 业务错误；401 业务错误；403 业务错误；404 业务错误；409 业务错误；422 业务错误；500 业务错误。</p>
   *
   * @param body 请求正文或待写入的业务 JSON
   * @param r 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @PostMapping("/api/v1/teaching/classes/join")
  public ResponseEntity<?> joinClass(@RequestBody JsonNode body, HttpServletRequest r) { // 按班级编号加入。
    String user = validate("op104", body, Map.of(), r);
    return result("op104", teaching.joinClass(user, body.path("code").asText()), r);
  }

  /**
   * 提交文本作业；提取当前请求参数并委托对应业务服务，返回约定的接口响应。
   * <p>HTTP 接口：{@code POST /api/v1/teaching/tasks/{id}/submission}；操作标识：{@code op105}。</p>
   * <p>契约说明：提交文本作业，校验角色权限和资源归属。</p>
   * <p>请求参数：path id（必填）；header X-CSRF-Token（必填）。</p>
   * <p>请求正文：application/json，模型 TeachingSubmissionInput。</p>
   * <p>响应约定：201 提交文本作业成功；400 业务错误；401 业务错误；403 业务错误；404 业务错误；409 业务错误；422 业务错误；500 业务错误。</p>
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param body 请求正文或待写入的业务 JSON
   * @param r 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @PostMapping("/api/v1/teaching/tasks/{id}/submission")
  public ResponseEntity<?> submit(@PathVariable String id, @RequestBody JsonNode body, HttpServletRequest r) { // 提交文本作业。
    String user = validate("op105", body, Map.of("id", id), r);
    return result("op105", teaching.submit(user, id, body), r);
  }

  /**
   * 批改作业并给分；提取当前请求参数并委托对应业务服务，返回约定的接口响应。
   * <p>HTTP 接口：{@code PATCH /api/v1/teacher/tasks/{id}/grade}；操作标识：{@code op106}。</p>
   * <p>契约说明：批改作业并给分，校验角色权限和资源归属。</p>
   * <p>请求参数：path id（必填）；header X-CSRF-Token（必填）。</p>
   * <p>请求正文：application/json，模型 TeachingGradeInput。</p>
   * <p>响应约定：200 批改作业并给分成功；400 业务错误；401 业务错误；403 业务错误；404 业务错误；409 业务错误；422 业务错误；500 业务错误。</p>
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param body 请求正文或待写入的业务 JSON
   * @param r 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @PatchMapping("/api/v1/teacher/tasks/{id}/grade")
  public ResponseEntity<?> grade(@PathVariable String id, @RequestBody JsonNode body, HttpServletRequest r) { // 批改作业并给分。
    String user = validate("op106", body, Map.of("id", id), r);
    return result("op106", teaching.grade(user, id, body), r);
  }

  /**
   * 退出班级；提取当前请求参数并委托对应业务服务，返回约定的接口响应。
   * <p>HTTP 接口：{@code DELETE /api/v1/teaching/classes/{id}}；操作标识：{@code op107}。</p>
   * <p>契约说明：退出班级，校验角色权限和资源归属。</p>
   * <p>请求参数：path id（必填）；header X-CSRF-Token（必填）。</p>
   * <p>响应约定：200 退出班级成功；400 业务错误；401 业务错误；403 业务错误；404 业务错误；409 业务错误；422 业务错误；500 业务错误。</p>
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param r 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @DeleteMapping("/api/v1/teaching/classes/{id}")
  public ResponseEntity<?> leaveClass(@PathVariable String id, HttpServletRequest r) { // 退出班级。
    String user = validate("op107", null, Map.of("id", id), r);
    return result("op107", teaching.leaveClass(user, id), r);
  }

  /**
   * 向班级成员布置任务；提取当前请求参数并委托对应业务服务，返回约定的接口响应。
   * <p>HTTP 接口：{@code POST /api/v1/teacher/classes/{id}/tasks}；操作标识：{@code op108}。</p>
   * <p>契约说明：向班级成员布置任务，校验角色权限和资源归属。</p>
   * <p>请求参数：path id（必填）；header X-CSRF-Token（必填）。</p>
   * <p>请求正文：application/json，模型 TeachingClassTaskInput。</p>
   * <p>响应约定：201 向班级成员布置任务成功；400 业务错误；401 业务错误；403 业务错误；404 业务错误；409 业务错误；422 业务错误；500 业务错误。</p>
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param body 请求正文或待写入的业务 JSON
   * @param r 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @PostMapping("/api/v1/teacher/classes/{id}/tasks")
  public ResponseEntity<?> publishToClass(@PathVariable String id, @RequestBody JsonNode body, HttpServletRequest r) { // 向班级成员布置任务。
    String user = validate("op108", body, Map.of("id", id), r);
    return result("op108", teaching.publishToClass(user, id, body), r);
  }

  /**
   * 查看本人班级成员；提取当前请求参数并委托对应业务服务，返回约定的接口响应。
   * <p>HTTP 接口：{@code GET /api/v1/teacher/classes/{id}/students}；操作标识：{@code op109}。</p>
   * <p>契约说明：查看本人班级成员，校验角色及资源归属。</p>
   * <p>请求参数：path id（必填）。</p>
   * <p>响应约定：200 查看本人班级成员成功；400 业务错误；401 业务错误；403 业务错误；404 业务错误；409 业务错误；422 业务错误；500 业务错误。</p>
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param r 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @GetMapping("/api/v1/teacher/classes/{id}/students")
  public ResponseEntity<?> classRoster(@PathVariable String id, HttpServletRequest r) { // 查看本人班级成员。
    String user = validate("op109", null, Map.of("id", id), r);
    return result("op109", teaching.classRoster(user, id), r);
  }

  /**
   * 向多个班级及选定学生发布同一教学任务；提取当前请求参数并委托对应业务服务，返回约定的接口响应。
   * <p>HTTP 接口：{@code POST /api/v1/teacher/tasks/publish}；操作标识：{@code op110}。</p>
   * <p>契约说明：向多个班级及选定学生发布同一教学任务，校验角色及资源归属。</p>
   * <p>请求参数：header X-CSRF-Token（必填）。</p>
   * <p>请求正文：application/json，模型 TeachingBatchInput。</p>
   * <p>响应约定：201 向多个班级及选定学生发布同一教学任务成功；400 业务错误；401 业务错误；403 业务错误；404 业务错误；409 业务错误；422 业务错误；500 业务错误。</p>
   *
   * @param body 请求正文或待写入的业务 JSON
   * @param r 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @PostMapping("/api/v1/teacher/tasks/publish")
  public ResponseEntity<?> publishBatch(@RequestBody JsonNode body, HttpServletRequest r) { // 向多个班级及选定学生发布同一教学任务。
    String user = validate("op110", body, Map.of(), r);
    return result("op110", teaching.publishBatch(user, body), r);
  }

  /**
   * 提交带附件的作业；提取当前请求参数并委托对应业务服务，返回约定的接口响应。
   * <p>HTTP 接口：{@code POST /api/v1/teaching/tasks/{id}/submission/attachment}；操作标识：{@code op111}。</p>
   * <p>契约说明：提交带附件的作业，校验角色及资源归属。</p>
   * <p>请求参数：path id（必填）；header X-CSRF-Token（必填）。</p>
   * <p>请求正文：multipart/form-data，模型 TeachingAttachmentSubmissionInput。</p>
   * <p>响应约定：201 提交带附件的作业成功；400 业务错误；401 业务错误；403 业务错误；404 业务错误；409 业务错误；422 业务错误；500 业务错误。</p>
   * <p>业务拒绝：INVALID_REQUEST：作业版本无效；INVALID_REQUEST：请选择作业附件。</p>
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param version 调用方期望的资源版本或当前认证版本，供并发或登录有效性检查
   * @param content 聊天、作业或通知的正文内容
   * @param file 上传的文件对象
   * @param r 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   * @throws IOException 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @PostMapping("/api/v1/teaching/tasks/{id}/submission/attachment")
  public ResponseEntity<?> submitAttachment(@PathVariable String id, @RequestParam(defaultValue = "") String version,
      @RequestParam(defaultValue = "") String content, @RequestParam(required = false) MultipartFile file,
      @RequestParam(required = false) String fileId, HttpServletRequest r)
      throws IOException { // 提交带附件的作业。
    contract.request("op111", com.fasterxml.jackson.databind.node.NullNode.instance, Map.of("id", id), r);
    int taskVersion;
    try {
      taskVersion = Integer.parseInt(version);
    } catch (NumberFormatException e) {
      throw new ApiException(400, "INVALID_REQUEST", "作业版本无效");
    }
    return result("op111",
        teaching.submitAttachment(sessions.user(r), id, taskVersion, content, file, fileId), r);
  }

  /**
   * 以当前学生身份校验教学任务与附件访问权，并返回作业附件下载响应。
   * <p>HTTP 接口：{@code GET /api/v1/teaching/tasks/{id}/submission/attachment}；操作标识：{@code op112}。</p>
   * <p>契约说明：下载自己的作业附件，校验角色及资源归属。</p>
   * <p>请求参数：path id（必填）。</p>
   * <p>响应约定：200 下载自己的作业附件成功；400 业务错误；401 业务错误；403 业务错误；404 业务错误；409 业务错误；422 业务错误；500 业务错误。</p>
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param r 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @GetMapping("/api/v1/teaching/tasks/{id}/submission/attachment")
  public ResponseEntity<?> studentAttachment(@PathVariable String id, HttpServletRequest r) { // 以当前学生身份校验教学任务与附件访问权，并返回作业附件下载响应。
    return attachment("op112", id, false, r);
  }

  /**
   * 以当前老师身份校验教学任务及指导关系，返回其可访问的作业附件下载响应。
   * <p>HTTP 接口：{@code GET /api/v1/teacher/tasks/{id}/submission/attachment}；操作标识：{@code op113}。</p>
   * <p>契约说明：下载所布置任务的作业附件，校验角色及资源归属。</p>
   * <p>请求参数：path id（必填）。</p>
   * <p>响应约定：200 下载所布置任务的作业附件成功；400 业务错误；401 业务错误；403 业务错误；404 业务错误；409 业务错误；422 业务错误；500 业务错误。</p>
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param r 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @GetMapping("/api/v1/teacher/tasks/{id}/submission/attachment")
  public ResponseEntity<?> teacherAttachment(@PathVariable String id, HttpServletRequest r) { // 以当前老师身份校验教学任务及指导关系，返回其可访问的作业附件下载响应。
    return attachment("op113", id, true, r);
  }

  /**
   * 下载老师随任务下发的作业附件；提取当前请求参数并委托对应业务服务，返回约定的接口响应。
   * <p>HTTP 接口：{@code GET /api/v1/teaching/tasks/{id}/attachments/{attachmentId}}；操作标识：{@code op907}。</p>
   * <p>契约说明：任务所属学生或布置该任务的老师可下载，校验角色及资源归属。</p>
   * <p>请求参数：path id（必填）；path attachmentId（必填）。</p>
   * <p>响应约定：200 下载作业附件成功；400 业务错误；401 业务错误；403 业务错误；404 业务错误；500 业务错误。</p>
   *
   * @param id 教学任务 ID
   * @param attachmentId 附件 ID
   * @param r 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及附件字节内容的接口响应
   */
  @GetMapping("/api/v1/teaching/tasks/{id}/attachments/{attachmentId}")
  public ResponseEntity<?> taskAttachment(@PathVariable String id, @PathVariable String attachmentId,
      HttpServletRequest r) { // 下载老师随任务下发的作业附件。
    String user = validate("op907", null, Map.of("id", id, "attachmentId", attachmentId), r);
    var file = teaching.taskAttachment(user, id, attachmentId);
    return attachmentResponse(file.fileName(), file.contentType(), file.storageKey(), file.bytes(), r);
  }

  /**
   * 将已通过教学归属校验的附件构造成下载响应，设置文件名与内容类型等响应头。
   *
   * @param operation 业务操作标识
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param teacher 老师用户 ID，参与教学归属和师生关系检查
   * @param r 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  private ResponseEntity<?> attachment(String operation, String id, boolean teacher, HttpServletRequest r) { // 将已通过教学归属校验的附件构造成下载响应，设置文件名与内容类型等响应头。
    String user = validate(operation, null, Map.of("id", id), r);
    var file = teaching.downloadAttachment(user, id, teacher);
    return attachmentResponse(file.fileName(), "application/octet-stream", file.storageKey(), file.bytes(), r);
  }

  /**
   * 存储化的附件按 Range 流式返回；历史行仍从库里读出的字节整体返回。
   *
   * @param fileName 下载时展示的文件名
   * @param contentType 内容类型
   * @param storageKey 存储键，历史行为 null
   * @param legacyBytes 历史行字节
   * @param r 当前 HTTP 请求，提供 Range 与 If-None-Match
   * @return 200/206/304/416 之一
   */
  private ResponseEntity<?> attachmentResponse(String fileName, String contentType, String storageKey,
      byte[] legacyBytes, HttpServletRequest r) { // 存储化附件走流式，历史行回退为字节响应。
    if (storageKey != null)
      return downloads.respond(storageKey, fileName, contentType, downloads.size(storageKey),
          r.getHeader("Range"), r.getHeader("If-None-Match"));
    MediaType type;
    try { type = MediaType.parseMediaType(contentType); }
    catch (RuntimeException e) { type = MediaType.APPLICATION_OCTET_STREAM; }
    return ResponseEntity.ok().cacheControl(CacheControl.noStore())
        .contentType(type)
        .header(HttpHeaders.CONTENT_DISPOSITION,
            ContentDisposition.attachment().filename(fileName, StandardCharsets.UTF_8).build().toString())
        .body(legacyBytes);
  }
}
