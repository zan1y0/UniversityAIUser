/**
 * 文件说明：角色授权、撤销、师生关系、任务作业和跨用户访问限制的测试，验证正常流程、关键边界及回归行为。
 */
package com.kaoyan.ai;

import static com.kaoyan.ai.common.util.Jsons.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.kaoyan.ai.web.contract.ContractRegistry;
import com.kaoyan.ai.model.auth.data.UserAccount;
import com.kaoyan.ai.mapper.auth.RbacMapper;
import com.kaoyan.ai.repository.auth.UserAccountRepository;
import com.kaoyan.ai.service.exam.ExamDeadlineService;
import com.kaoyan.ai.service.job.JobRecovery;
import com.kaoyan.ai.service.job.JobWorker;
import com.kaoyan.ai.service.job.PolicyImportService;
import com.kaoyan.ai.service.study.ReminderService;
import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.*;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.*;
import org.springframework.transaction.annotation.Transactional;

/**
 * 角色授权、撤销、师生关系、任务作业和跨用户访问限制的测试，验证正常流程、关键边界及回归行为。
 * <p>测试范围：通过本类用例准备隔离数据并断言相关业务行为；真实数据库或中间件测试按其前置条件运行。</p>
 * <p>主要协作依赖：{@code JobRecovery recovery}；{@code JobWorker worker}；{@code ExamDeadlineService deadline}；{@code ReminderService reminder}；{@code PolicyImportService policy}；{@code MockMvc mvc}；{@code UserAccountRepository users}；{@code RbacMapper roles}；{@code com.kaoyan.ai.mapper.auth.IdentityMapper identities}；{@code ContractRegistry contract}。</p>
 */
@SpringBootTest(classes=KaoyanAiApplication.class,properties={
  "spring.datasource.url=jdbc:h2:mem:rbac;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
  "app.seed-local=false",
  "app.mq.enabled=false"})
@ActiveProfiles("local")
@AutoConfigureMockMvc
@Transactional
class RbacIntegrationTests {
  @MockBean JobRecovery recovery;
  @MockBean JobWorker worker;
  @MockBean ExamDeadlineService deadline;
  @MockBean ReminderService reminder;
  @MockBean PolicyImportService policy;
  @Autowired MockMvc mvc;
  @Autowired UserAccountRepository users;
  @Autowired RbacMapper roles;
  @Autowired com.kaoyan.ai.mapper.auth.IdentityMapper identities;
  @Autowired ContractRegistry contract;
  private static final String PASSWORD="RbacTest2026!";
  private String student,other,teacher,anotherTeacher;
  private String studentName,otherName,teacherName,anotherName;

  /**
   * 当前订阅或测试客户端上下文，保存连接、认证或请求状态供所属流程使用。
   * <p>测试范围：通过本类用例准备隔离数据并断言相关业务行为；真实数据库或中间件测试按其前置条件运行。</p>
   */
  private static class Client {
    private static final java.util.concurrent.atomic.AtomicInteger sequence=new java.util.concurrent.atomic.AtomicInteger();
    final String ip="198.18.0."+sequence.incrementAndGet();
    MockHttpSession session; Cookie cookie; String csrf;
  }
  /**
   * 准备具有不同角色和关系的测试账号。
   */
  @BeforeEach void accounts() { // 准备具有不同角色和关系的测试账号。
    studentName="s_"+id().substring(0,8);otherName="o_"+id().substring(0,8);
    teacherName="t_"+id().substring(0,8);anotherName="u_"+id().substring(0,8);
    student=account(studentName,false);other=account(otherName,false);
    teacher=account(teacherName,true);anotherTeacher=account(anotherName,true);
  }
  /**
   * 创建或查找单个测试账号并设置所需角色或口令。
   *
   * @param name 当前操作使用的字段名、模型名或展示名称
   * @param teacher 老师用户 ID，参与教学归属和师生关系检查
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   */
  private String account(String name,boolean teacher) { // 创建或查找单个测试账号并设置所需角色或口令。
    String user=id();
    var account = new UserAccount(user, name, name, new BCryptPasswordEncoder(4).encode(PASSWORD));
    if (teacher) users.createTeacher(account);
    else users.create(account);
    identities.markDevelopmentAccount(user, name + "@example.test");
    if (teacher) identities.changePassword(user, account.passwordHash());
    return user;
  }
  /**
   * 创建携带测试用户身份、CSRF 及正文的 HTTP 请求。
   *
   * @param c 领域请求上下文，包含用户及请求参数
   * @param method HTTP 请求方法
   * @param path 请求路径或资源路径
   * @param body 请求正文或待写入的业务 JSON
   * @param expected 用于判定的标准答案
   * @return 处理得到的 {@code MvcResult} 对象，供调用链后续步骤使用
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  private MvcResult request(Client c,String method,String path,JsonNode body,int expected) throws Exception { // 创建携带测试用户身份、CSRF 及正文的 HTTP 请求。
    var req=org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request(HttpMethod.valueOf(method),"/api/v1"+path);
    req.with(r->{r.setRemoteAddr(c.ip);return r;});
    if(c.session!=null)req.session(c.session);
    if(c.cookie!=null)req.cookie(c.cookie);
    if(c.csrf!=null)req.header("X-CSRF-Token",c.csrf);
    if(body!=null)req.contentType(MediaType.APPLICATION_JSON).content(body.toString());
    var result=mvc.perform(req).andReturn();
    assertEquals(expected,result.getResponse().getStatus(),
        method+" "+path+" "+result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    c.session=(MockHttpSession)result.getRequest().getSession(false);
    if(result.getResponse().getCookie("AUTH_TOKEN")!=null)c.cookie=result.getResponse().getCookie("AUTH_TOKEN");
    return result;
  }
  /**
   * 解析统一响应中的业务数据节点，供测试断言使用。
   *
   * @param c 领域请求上下文，包含用户及请求参数
   * @param method HTTP 请求方法
   * @param path 请求路径或资源路径
   * @param body 请求正文或待写入的业务 JSON
   * @param expected 用于判定的标准答案
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  private JsonNode data(Client c,String method,String path,JsonNode body,int expected) throws Exception { // 解析统一响应中的业务数据节点，供测试断言使用。
    return parse(request(c,method,path,body,expected).getResponse().getContentAsString(StandardCharsets.UTF_8)).path("data");
  }
  /**
   * 获取并保存测试客户端的 CSRF 令牌，供后续写请求复用。
   *
   * @param c 领域请求上下文，包含用户及请求参数
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  private void csrf(Client c) throws Exception { // 获取并保存测试客户端的 CSRF 令牌，供后续写请求复用。
    c.csrf=data(c,"GET","/session/csrf",null,200).path("token").asText();
  }
  /**
   * 执行测试登录并保存会话、Cookie 和 CSRF 等客户端状态。
   *
   * @param name 当前操作使用的字段名、模型名或展示名称
   * @param role 角色编码，例如 STUDENT、TEACHER 或 ADMIN
   * @return 处理得到的 {@code Client} 对象，供调用链后续步骤使用
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  private Client login(String name,String role) throws Exception { // 执行测试登录并保存会话、Cookie 和 CSRF 等客户端状态。
    Client c=new Client();csrf(c);
    var identity=data(c,"POST","/auth/login",obj("email",name+"@example.test","password",PASSWORD),200);
    assertEquals(role,identity.path("activeRole").asText());csrf(c);return c;
  }
  /**
   * 为测试师生创建教学任务，供权限和状态流转断言使用。
   *
   * @param t 参与处理的题目、任务或目录记录
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  private JsonNode task(Client t) throws Exception { // 为测试师生创建教学任务，供权限和状态流转断言使用。
    return data(t,"POST","/teacher/tasks",obj("studentId",student,"title","练习并复盘",
        "description","完成数学专项练习","deadline",Instant.now().plusSeconds(3600).toString()),201);
  }

  /**
   * 验证登录或注册不能任意提升角色，撤销已有角色及时生效。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Test void rolesAreNotGrantedByLoginOrRegistrationAndRevocationIsImmediate() throws Exception { // 验证登录或注册不能任意提升角色，撤销已有角色及时生效。
    Client c=new Client();csrf(c);
    request(c,"POST","/auth/login",obj("email",studentName+"@example.test","password",PASSWORD,"role","TEACHER"),422);
    request(c,"POST","/auth/login",obj("email",teacherName+"@example.test","password",PASSWORD,"role","STUDENT"),422);
    request(c,"POST","/auth/register",obj("loginName","forged_"+id().substring(0,8),"password",PASSWORD,"displayName","伪造","role","TEACHER"),422);
    var s=login(studentName,"STUDENT");request(s,"GET","/teacher/students",null,403);
    var t=login(teacherName,"TEACHER");request(t,"GET","/teacher/students",null,200);
    request(t,"GET","/analytics/overview?from=2026-11-01&to=2026-11-08&timezone=Asia/Shanghai",null,403);
    roles.revoke(teacher,"TEACHER");request(t,"GET","/teacher/students",null,403);
  }

  /**
   * 验证指导关系、任务布置和学生完成可走通完整链路。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Test void guidanceTaskAndStudentCompletionRoundTrip() throws Exception { // 验证指导关系、任务布置和学生完成可走通完整链路。
    var s=login(studentName,"STUDENT");var t=login(teacherName,"TEACHER");
    assertEquals(0,data(t,"GET","/teacher/students",null,200).path("items").size());
    data(s,"POST","/teaching/teachers/"+teacher,null,200);
    assertEquals(student,data(t,"GET","/teacher/students",null,200).path("items").get(0).path("id").asText());
    var summary=data(t,"GET","/teacher/students/"+student+"/summary",null,200);
    assertEquals(0,summary.path("statistics").path("attemptCount").asInt());
    assertFalse(summary.toString().contains("password"));
    var work=task(t);String id=work.path("id").asText();
    assertEquals(1,data(s,"GET","/teaching/tasks",null,200).path("items").size());
    var finished=data(s,"PATCH","/teaching/tasks/"+id+"/complete",obj("version",1),200);
    assertEquals("completed",finished.path("status").asText());assertEquals(2,finished.path("version").asInt());
    request(s,"PATCH","/teaching/tasks/"+id+"/complete",obj("version",1),409);
    assertEquals("completed",data(t,"GET","/teacher/tasks",null,200).path("items").get(0).path("status").asText());
    var cancelled=task(t);
    assertEquals("cancelled",data(t,"PATCH","/teacher/tasks/"+cancelled.path("id").asText()+"/cancel",obj("version",1),200).path("status").asText());
  }

  /**
   * 验证资源归属和指导授权阻止跨用户读取及写入。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Test void ownershipAndConsentPreventCrossUserAccessAndWrites() throws Exception { // 验证资源归属和指导授权阻止跨用户读取及写入。
    var s=login(studentName,"STUDENT");var o=login(otherName,"STUDENT");
    var t=login(teacherName,"TEACHER");var u=login(anotherName,"TEACHER");
    request(t,"GET","/teacher/students/"+student+"/summary",null,403);
    request(s,"POST","/teaching/teachers/"+teacher,null,200);var work=task(t);String id=work.path("id").asText();
    request(u,"GET","/teacher/students/"+student+"/summary",null,403);
    request(u,"POST","/teacher/tasks",obj("studentId",student,"title","越权","description","","deadline",Instant.now().plusSeconds(300).toString()),403);
    request(u,"PATCH","/teacher/tasks/"+id+"/cancel",obj("version",1),404);
    request(o,"PATCH","/teaching/tasks/"+id+"/complete",obj("version",1),404);
    request(s,"PATCH","/teaching/tasks/"+id+"/complete",obj("version",1,"studentId",other),400);
    request(s,"DELETE","/teaching/teachers/"+teacher,null,200);
    request(t,"GET","/teacher/students/"+student+"/summary",null,403);
    request(t,"PATCH","/teacher/tasks/"+id+"/cancel",obj("version",1),403);
    request(s,"PATCH","/teaching/tasks/"+id+"/complete",obj("version",1),403);
    assertEquals(0,data(s,"GET","/teaching/tasks",null,200).path("items").size());
  }

  /**
   * 验证教学写操作要求 CSRF，缺少身份返回 401。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Test void teachingWritesRequireCsrfAndMissingIdentityIs401() throws Exception { // 验证教学写操作要求 CSRF，缺少身份返回 401。
    request(new Client(),"GET","/teacher/students",null,401);
    var s=login(studentName,"STUDENT");s.csrf=null;
    request(s,"POST","/teaching/teachers/"+teacher,null,403);
  }

  /**
   * 验证班级码加入、任务发布、作业提交及批改流程正确。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Test void classCodeEnrollmentAssignmentSubmissionAndGrading() throws Exception { // 验证班级码加入、任务发布、作业提交及批改流程正确。
    var s = login(studentName, "STUDENT");
    var o = login(otherName, "STUDENT");
    var t = login(teacherName, "TEACHER");
    var u = login(anotherName, "TEACHER");
    String code = id().substring(0, 8).toUpperCase(java.util.Locale.ROOT);
    String classId = data(t, "POST", "/teacher/classes", obj("name", "数学一班", "code", code), 201).path("id").asText();
    request(u, "POST", "/teacher/classes", obj("name", "重复班级", "code", code.toLowerCase(java.util.Locale.ROOT)), 409);
    request(s, "POST", "/teacher/classes", obj("name", "越权", "code", code), 403);
    for (var member : java.util.List.of(s, o)) {
      assertEquals(classId, data(member, "POST", "/teaching/classes/join",
          obj("code", code.toLowerCase(java.util.Locale.ROOT)), 200).path("id").asText());
    }
    request(s, "POST", "/teaching/classes/join", obj("code", code), 200);
    assertEquals(2, data(t, "GET", "/teacher/classes", null, 200).path("items").get(0).path("memberCount").asInt());
    assertEquals(1, data(s, "GET", "/teaching/classes", null, 200).path("items").size());
    assertEquals(0, data(u, "GET", "/teacher/classes", null, 200).path("items").size());

    var work = obj("title", "解题过程", "description", "提交详细步骤",
        "deadline", Instant.now().plusSeconds(3600).toString(), "requiresSubmission", true);
    request(u, "POST", "/teacher/classes/" + classId + "/tasks", work, 404);
    assertEquals(2, data(t, "POST", "/teacher/classes/" + classId + "/tasks", work, 201).path("assignedCount").asInt());
    var assigned = data(s, "GET", "/teaching/tasks", null, 200).path("items").get(0);
    assertEquals(classId, assigned.path("classId").asText());
    assertTrue(assigned.path("requiresSubmission").asBoolean());
    String taskId = assigned.path("id").asText();
    var notices = data(s, "GET", "/news/notifications?unreadOnly=true", null, 200);
    assertEquals(1, notices.path("total").asInt());
    var notice = notices.path("items").get(0);
    assertEquals("teaching.task.assigned", notice.path("type").asText());
    assertEquals(taskId, notice.path("resourceId").asText());
    assertTrue(notice.path("content").asText().contains("数学一班（" + code + "）"));
    assertTrue(notice.path("content").asText().contains("截止时间"));
    assertTrue(notice.path("createdAt").asText().endsWith("Z"));
    var otherNotice = data(o, "GET", "/news/notifications?unreadOnly=true", null, 200).path("items").get(0);
    assertNotEquals(taskId, otherNotice.path("resourceId").asText());
    String readNotice = "/news/notifications/" + notice.path("id").asText() + "/read";
    request(o, "POST", readNotice, obj("version", 1), 404);
    assertTrue(data(s, "POST", readNotice, obj("version", 1), 200).path("read").asBoolean());
    assertEquals(0, data(s, "GET", "/news/notifications?unreadOnly=true", null, 200).path("total").asInt());
    assertEquals(taskId, data(s, "GET", "/teaching/tasks/" + taskId, null, 200).path("id").asText());
    request(o, "GET", "/teaching/tasks/" + taskId, null, 404);
    request(t, "GET", "/teaching/tasks/" + taskId, null, 403);
    String submit = "/teaching/tasks/" + taskId + "/submission";
    String grade = "/teacher/tasks/" + taskId + "/grade";
    request(s, "PATCH", "/teaching/tasks/" + taskId + "/complete", obj("version", 1), 409);
    request(t, "PATCH", grade, obj("version", 1, "score", 80, "feedback", ""), 409);
    request(o, "POST", submit, obj("version", 1, "content", "越权提交"), 404);
    var submitted = data(s, "POST", submit, obj("version", 1, "content", "先写出方程，再求解。"), 201);
    assertEquals("submitted", submitted.path("status").asText());
    assertTrue(submitted.path("submission").path("score").isNull());
    request(s, "POST", submit, obj("version", 1, "content", "重复提交"), 409);
    request(u, "PATCH", grade, obj("version", 2, "score", 80, "feedback", ""), 404);
    request(t, "PATCH", grade, obj("version", 2, "score", 101, "feedback", ""), 400);
    var graded = data(t, "PATCH", grade, obj("version", 2, "score", 95, "feedback", "步骤清楚。"), 200);
    assertEquals("graded", graded.path("status").asText());
    request(t, "PATCH", grade, obj("version", 2, "score", 50, "feedback", ""), 409);
    var result = data(s, "GET", "/teaching/tasks/" + taskId, null, 200).path("submission");
    assertEquals(95, result.path("score").asInt());
    assertEquals("步骤清楚。", result.path("feedback").asText());
    request(s, "DELETE", "/teaching/classes/" + classId, null, 200);
    assertEquals(0, data(s, "GET", "/teaching/tasks", null, 200).path("items").size());
  }

  /**
   * 验证数据库集成测试创建的账号能够按事务回滚。
   */
  @org.springframework.test.context.transaction.AfterTransaction
  void mysqlAndH2TestAccountsAreRolledBack() { // 验证数据库集成测试创建的账号能够按事务回滚。
    assertTrue(users.findById(student).isEmpty());
    assertTrue(users.findById(teacher).isEmpty());
  }

  /**
   * 验证跨班级发布保持同一发布关联，并限制附件下载范围。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Test void publishesOneTaskAcrossClassesAndRestrictsAttachmentDownloads() throws Exception { // 验证跨班级发布保持同一发布关联，并限制附件下载范围。
    var t = login(teacherName, "TEACHER");
    var s = login(studentName, "STUDENT");
    var o = login(otherName, "STUDENT");
    var unrelatedTeacher = login(anotherName, "TEACHER");
    String codeA = id().substring(0, 8);
    String codeB = id().substring(0, 8);
    String classA = data(t, "POST", "/teacher/classes", obj("name", "甲班", "code", codeA), 201).path("id").asText();
    String classB = data(t, "POST", "/teacher/classes", obj("name", "乙班", "code", codeB), 201).path("id").asText();
    request(s, "POST", "/teaching/classes/join", obj("code", codeA), 200);
    request(o, "POST", "/teaching/classes/join", obj("code", codeA), 200);
    request(o, "POST", "/teaching/classes/join", obj("code", codeB), 200);
    assertEquals(2, data(t, "GET", "/teacher/classes/" + classA + "/students", null, 200).path("items").size());
    request(unrelatedTeacher, "GET", "/teacher/classes/" + classA + "/students", null, 404);
    var batch = obj("title", "作业附件", "description", "请上传附件",
        "deadline", Instant.now().plusSeconds(3600).toString(), "requiresSubmission", true,
        "classes", arr(obj("classId", classA, "studentIds", arr(student)), obj("classId", classB)));
    request(unrelatedTeacher, "POST", "/teacher/tasks/publish", batch, 404);
    assertEquals(2, data(t, "POST", "/teacher/tasks/publish", batch, 201).path("assignedCount").asInt());
    var studentTasks = data(s, "GET", "/teaching/tasks", null, 200).path("items");
    var otherTasks = data(o, "GET", "/teaching/tasks", null, 200).path("items");
    assertEquals(1, studentTasks.size());
    assertEquals(1, otherTasks.size());
    assertEquals(classB, otherTasks.get(0).path("classId").asText());
    assertEquals(studentTasks.get(0).path("publicationId"), otherTasks.get(0).path("publicationId"));
    assertEquals(1, data(s, "GET", "/news/notifications?unreadOnly=true", null, 200).path("total").asInt());
    String taskId = studentTasks.get(0).path("id").asText();
    String attachment = "/tasks/" + taskId + "/submission/attachment";
    byte[] bytes = "%PDF-1.7\nHomework".getBytes(StandardCharsets.UTF_8);
    var file = new MockMultipartFile("file", "答案.pdf", "application/pdf", bytes);
    var uploaded = mvc.perform(multipart("/api/v1/teaching" + attachment).file(file).param("version", "1")
        .session(s.session).cookie(s.cookie).header("X-CSRF-Token", s.csrf)).andReturn();
    assertEquals(201, uploaded.getResponse().getStatus(), uploaded.getResponse().getContentAsString(StandardCharsets.UTF_8));
    var submission = parse(uploaded.getResponse().getContentAsString(StandardCharsets.UTF_8)).path("data").path("submission");
    assertEquals("", submission.path("content").asText());
    assertEquals("答案.pdf", submission.path("attachment").path("fileName").asText());
    assertArrayEquals(bytes, request(t, "GET", "/teacher" + attachment, null, 200).getResponse().getContentAsByteArray());
    assertArrayEquals(bytes, request(s, "GET", "/teaching" + attachment, null, 200).getResponse().getContentAsByteArray());
    var duplicate = mvc.perform(multipart("/api/v1/teaching" + attachment)
        .file(new MockMultipartFile("file", "changed.pdf", "application/pdf", new byte[]{1, 2, 3}))
        .param("version", "1").session(s.session).cookie(s.cookie).header("X-CSRF-Token", s.csrf)).andReturn();
    assertEquals(409, duplicate.getResponse().getStatus());
    assertArrayEquals(bytes, request(s, "GET", "/teaching" + attachment, null, 200).getResponse().getContentAsByteArray());
    // 附件已搬到存储后端：Range 必须走 206 + Content-Range，断点续传才有依据。
    var ranged = mvc.perform(get("/api/v1/teacher" + attachment).session(t.session).cookie(t.cookie)
        .header("Range", "bytes=0-3")).andReturn();
    assertEquals(206, ranged.getResponse().getStatus());
    assertEquals("bytes 0-3/" + bytes.length, ranged.getResponse().getHeader("Content-Range"));
    assertArrayEquals(java.util.Arrays.copyOf(bytes, 4), ranged.getResponse().getContentAsByteArray());
    var outOfRange = mvc.perform(get("/api/v1/teacher" + attachment).session(t.session).cookie(t.cookie)
        .header("Range", "bytes=9999-")).andReturn();
    assertEquals(416, outOfRange.getResponse().getStatus());
    assertEquals("bytes */" + bytes.length, outOfRange.getResponse().getHeader("Content-Range"));
    // 大附件路径：另发一条作业，先用分片上传拿到 fileId，再按 fileId 提交，下载字节必须完全一致。
    var bulkBatch = obj("title", "大附件作业", "description", "请提交大附件",
        "deadline", Instant.now().plusSeconds(3600).toString(), "requiresSubmission", true,
        "classes", arr(obj("classId", classA, "studentIds", arr(student))));
    assertEquals(1, data(t, "POST", "/teacher/tasks/publish", bulkBatch, 201).path("assignedCount").asInt());
    String bulkTaskId = "";
    for (JsonNode item : data(s, "GET", "/teaching/tasks", null, 200).path("items")) {
      if ("大附件作业".equals(item.path("title").asText())) bulkTaskId = item.path("id").asText();
    }
    assertFalse(bulkTaskId.isEmpty());
    byte[] bulk = new byte[2 * 1024 * 1024 + 13];
    for (int i = 0; i < bulk.length; i++) bulk[i] = (byte) (i * 31 + 7);
    var opened = mvc.perform(post("/api/v1/files/uploads").contentType(MediaType.APPLICATION_JSON)
        .content(obj("fileName", "大附件.zip", "mimeType", "application/zip", "sizeBytes", bulk.length,
            "purpose", "attachment", "chunkSize", 8388608).toString())
        .session(s.session).cookie(s.cookie).header("X-CSRF-Token", s.csrf)).andReturn();
    assertEquals(201, opened.getResponse().getStatus(),
        opened.getResponse().getContentAsString(StandardCharsets.UTF_8));
    String uploadId = parse(opened.getResponse().getContentAsString(StandardCharsets.UTF_8)).path("data")
        .path("id").asText();
    var part = mvc.perform(put("/api/v1/files/uploads/" + uploadId + "/parts/0")
        .contentType(MediaType.APPLICATION_OCTET_STREAM).content(bulk)
        .session(s.session).cookie(s.cookie).header("X-CSRF-Token", s.csrf)).andReturn();
    assertEquals(200, part.getResponse().getStatus(), part.getResponse().getContentAsString(StandardCharsets.UTF_8));
    var completed = mvc.perform(post("/api/v1/files/uploads/" + uploadId + "/complete")
        .session(s.session).cookie(s.cookie).header("X-CSRF-Token", s.csrf)).andReturn();
    assertEquals(201, completed.getResponse().getStatus(),
        completed.getResponse().getContentAsString(StandardCharsets.UTF_8));
    String fileId = parse(completed.getResponse().getContentAsString(StandardCharsets.UTF_8)).path("data").path("id").asText();
    String bulkAttachment = "/tasks/" + bulkTaskId + "/submission/attachment";
    // file 与 fileId 都不给，服务端必须拒绝。
    var missing = mvc.perform(multipart("/api/v1/teaching" + bulkAttachment).param("version", "1")
        .session(s.session).cookie(s.cookie).header("X-CSRF-Token", s.csrf)).andReturn();
    assertEquals(400, missing.getResponse().getStatus());
    var referenced = mvc.perform(multipart("/api/v1/teaching" + bulkAttachment).param("version", "1")
        .param("fileId", fileId).session(s.session).cookie(s.cookie).header("X-CSRF-Token", s.csrf)).andReturn();
    assertEquals(201, referenced.getResponse().getStatus(),
        referenced.getResponse().getContentAsString(StandardCharsets.UTF_8));
    var bulkSubmission = parse(referenced.getResponse().getContentAsString(StandardCharsets.UTF_8)).path("data")
        .path("submission");
    assertEquals("大附件.zip", bulkSubmission.path("attachment").path("fileName").asText());
    assertEquals(bulk.length, bulkSubmission.path("attachment").path("sizeBytes").asInt());
    assertArrayEquals(bulk, request(t, "GET", "/teacher" + bulkAttachment, null, 200).getResponse().getContentAsByteArray());
    // 任务附件也可以引用已上传文件：老老师分片传完再发布，学生下载到的字节必须一致。
    byte[] taskBulk = new byte[1024 * 1024 + 17];
    for (int i = 0; i < taskBulk.length; i++) taskBulk[i] = (byte) (255 - (i % 251));
    var taskOpen = mvc.perform(post("/api/v1/files/uploads").contentType(MediaType.APPLICATION_JSON)
        .content(obj("fileName", "资料包.zip", "mimeType", "application/zip", "sizeBytes", taskBulk.length,
            "purpose", "attachment", "chunkSize", 8388608).toString())
        .session(t.session).cookie(t.cookie).header("X-CSRF-Token", t.csrf)).andReturn();
    assertEquals(201, taskOpen.getResponse().getStatus(),
        taskOpen.getResponse().getContentAsString(StandardCharsets.UTF_8));
    String taskUploadId = parse(taskOpen.getResponse().getContentAsString(StandardCharsets.UTF_8)).path("data")
        .path("id").asText();
    assertEquals(200, mvc.perform(put("/api/v1/files/uploads/" + taskUploadId + "/parts/0")
        .contentType(MediaType.APPLICATION_OCTET_STREAM).content(taskBulk)
        .session(t.session).cookie(t.cookie).header("X-CSRF-Token", t.csrf)).andReturn().getResponse().getStatus());
    var taskDone = mvc.perform(post("/api/v1/files/uploads/" + taskUploadId + "/complete")
        .session(t.session).cookie(t.cookie).header("X-CSRF-Token", t.csrf)).andReturn();
    assertEquals(201, taskDone.getResponse().getStatus(),
        taskDone.getResponse().getContentAsString(StandardCharsets.UTF_8));
    String taskFileId = parse(taskDone.getResponse().getContentAsString(StandardCharsets.UTF_8)).path("data")
        .path("id").asText();
    var withAttachment = obj("title", "带资料的作业", "description", "下载资料后作答",
        "deadline", Instant.now().plusSeconds(3600).toString(), "requiresSubmission", false,
        "classes", arr(obj("classId", classA, "studentIds", arr(student))),
        "attachments", arr(obj("fileName", "资料包.zip", "contentType", "application/zip", "fileId", taskFileId)));
    assertEquals(1, data(t, "POST", "/teacher/tasks/publish", withAttachment, 201).path("assignedCount").asInt());
    JsonNode attachedTask = null;
    for (JsonNode item : data(s, "GET", "/teaching/tasks", null, 200).path("items")) {
      if ("带资料的作业".equals(item.path("title").asText())) attachedTask = item;
    }
    assertNotNull(attachedTask);
    JsonNode attachmentMeta = attachedTask.path("attachments").path(0);
    assertEquals("资料包.zip", attachmentMeta.path("fileName").asText());
    assertEquals(taskBulk.length, attachmentMeta.path("sizeBytes").asInt());
    String attachmentPath = "/teaching/tasks/" + attachedTask.path("id").asText() + "/attachments/"
        + attachmentMeta.path("id").asText();
    assertArrayEquals(taskBulk, request(s, "GET", attachmentPath, null, 200).getResponse().getContentAsByteArray());
    request(o, "GET", "/teaching" + attachment, null, 404);
    request(unrelatedTeacher, "GET", "/teacher" + attachment, null, 404);
    assertEquals(97, data(t, "PATCH", "/teacher/tasks/" + taskId + "/grade",
        obj("version", 2, "score", 97, "feedback", "已检查附件"), 200).path("submission").path("score").asInt());
  }
}
