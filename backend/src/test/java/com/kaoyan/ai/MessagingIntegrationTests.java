/**
 * 文件说明：好友验证、消息持久化幂等、会话分页、已读及教学通知的测试，验证正常流程、关键边界及回归行为。
 */
package com.kaoyan.ai;

import static com.kaoyan.ai.common.util.Jsons.*;
import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.kaoyan.ai.model.auth.data.UserAccount;
import com.kaoyan.ai.mapper.auth.IdentityMapper;
import com.kaoyan.ai.mapper.messaging.MessagingMapper;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.*;
import org.springframework.transaction.annotation.Transactional;

/**
 * 好友验证、消息持久化幂等、会话分页、已读及教学通知的测试，验证正常流程、关键边界及回归行为。
 * <p>测试范围：通过本类用例准备隔离数据并断言相关业务行为；真实数据库或中间件测试按其前置条件运行。</p>
 * <p>主要协作依赖：{@code JobRecovery recovery}；{@code JobWorker worker}；{@code ExamDeadlineService deadline}；{@code ReminderService reminder}；{@code PolicyImportService policy}；{@code MockMvc mvc}；{@code UserAccountRepository users}；{@code IdentityMapper identities}；{@code RbacMapper roles}；{@code MessagingMapper messages}。</p>
 */
@SpringBootTest(properties={
    "spring.datasource.url=jdbc:h2:mem:messaging;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "app.seed-local=false", "app.mq.enabled=false", "app.cache.redis-enabled=false"})
@ActiveProfiles("local")
@AutoConfigureMockMvc
@Transactional
class MessagingIntegrationTests {
  @MockBean JobRecovery recovery;
  @MockBean JobWorker worker;
  @MockBean ExamDeadlineService deadline;
  @MockBean ReminderService reminder;
  @MockBean PolicyImportService policy;
  @Autowired MockMvc mvc;
  @Autowired UserAccountRepository users;
  @Autowired IdentityMapper identities;
  @Autowired RbacMapper roles;
  @Autowired MessagingMapper messages;
  @Autowired JdbcTemplate jdbc;
  String student, peer, teacher, outsider;
  Client s, p, t, o;
  static final String PASSWORD="MessageTest2026!";
  /**
   * 当前订阅或测试客户端上下文，保存连接、认证或请求状态供所属流程使用。
   * <p>测试范围：通过本类用例准备隔离数据并断言相关业务行为；真实数据库或中间件测试按其前置条件运行。</p>
   */
  static class Client {
    static final java.util.concurrent.atomic.AtomicInteger sequence = new java.util.concurrent.atomic.AtomicInteger();
    final String ip = "198.18.1." + sequence.incrementAndGet();
    MockHttpSession session; Cookie cookie; String csrf;
  }
  /**
   * 创建或查找单个测试账号并设置所需角色或口令。
   *
   * @param teacher 老师用户 ID，参与教学归属和师生关系检查
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   */
  String account(boolean teacher) { // 创建或查找单个测试账号并设置所需角色或口令。
    String user=id(), name="msg_"+user.substring(0,8);
    var account=new UserAccount(user,name,name,new BCryptPasswordEncoder(4).encode(PASSWORD));
    if (teacher) users.createTeacher(account); else users.create(account);
    identities.markDevelopmentAccount(user,user+"@example.test");
    if (teacher) identities.changePassword(user,account.passwordHash());
    return user;
  }
  /**
   * 创建携带测试用户身份、CSRF 及正文的 HTTP 请求。
   *
   * @param client 客户端生成的消息幂等标识
   * @param method HTTP 请求方法
   * @param path 请求路径或资源路径
   * @param body 请求正文或待写入的业务 JSON
   * @param expected 用于判定的标准答案
   * @return 处理得到的 {@code MvcResult} 对象，供调用链后续步骤使用
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  MvcResult request(Client client, String method, String path, JsonNode body, int expected) throws Exception { // 创建携带测试用户身份、CSRF 及正文的 HTTP 请求。
    var req=org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request(HttpMethod.valueOf(method),"/api/v1"+path);
    req.with(r -> { r.setRemoteAddr(client.ip); return r; });
    if(client.session!=null) req.session(client.session);
    if(client.cookie!=null) req.cookie(client.cookie);
    if(client.csrf!=null) req.header("X-CSRF-Token",client.csrf);
    if(body!=null) req.contentType(MediaType.APPLICATION_JSON).content(body.toString());
    var result=mvc.perform(req).andReturn();
    assertEquals(expected,result.getResponse().getStatus(),path+": "+result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    client.session=(MockHttpSession)result.getRequest().getSession(false);
    if(result.getResponse().getCookie("AUTH_TOKEN")!=null) client.cookie=result.getResponse().getCookie("AUTH_TOKEN");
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
  JsonNode data(Client c,String method,String path,JsonNode body,int expected) throws Exception { // 解析统一响应中的业务数据节点，供测试断言使用。
    return parse(request(c,method,path,body,expected).getResponse().getContentAsString(StandardCharsets.UTF_8)).path("data");
  }
  /**
   * 执行测试登录并保存会话、Cookie 和 CSRF 等客户端状态。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @return 处理得到的 {@code Client} 对象，供调用链后续步骤使用
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  Client login(String user) throws Exception { // 执行测试登录并保存会话、Cookie 和 CSRF 等客户端状态。
    var c=new Client();
    c.csrf=data(c,"GET","/session/csrf",null,200).path("token").asText();
    data(c,"POST","/auth/login",obj("email",user+"@example.test","password",PASSWORD),200);
    c.csrf=data(c,"GET","/session/csrf",null,200).path("token").asText();
    return c;
  }
  /**
   * 准备当前测试所需的账号、模拟依赖和初始业务数据。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @BeforeEach void setup() throws Exception { // 准备当前测试所需的账号、模拟依赖和初始业务数据。
    student=account(false);peer=account(false);teacher=account(true);outsider=account(false);
    s=login(student);p=login(peer);t=login(teacher);o=login(outsider);
  }
  /**
   * 为测试双方发送好友申请，准备好友验证流程。
   *
   * @param c 领域请求上下文，包含用户及请求参数
   * @param target 操作目标、接收对象或目标 JSON 节点
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  String apply(Client c,String target) throws Exception { // 为测试双方发送好友申请，准备好友验证流程。
    return data(c,"POST","/messages/requests",obj("userId",target,"greeting","一起学习吧"),200).path("id").asText();
  }
  /**
   * 在测试中发起并接受好友申请，建立聊天前置关系。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  void befriend() throws Exception { // 在测试中发起并接受好友申请，建立聊天前置关系。
    String id=apply(s,peer);data(p,"POST","/messages/requests/"+id+"/respond",obj("accept",true),200);
  }
  /**
   * 发送带客户端幂等键的测试聊天消息。
   *
   * @param c 领域请求上下文，包含用户及请求参数
   * @param peer 聊天对方用户 ID
   * @param client 客户端生成的消息幂等标识
   * @param content 聊天、作业或通知的正文内容
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  JsonNode send(Client c,String peer,String client,String content) throws Exception { // 发送带客户端幂等键的测试聊天消息。
    return data(c,"POST","/messages/chats/"+peer,obj("clientId",client,"content",content),200);
  }
  /**
   * 读取测试用户未读数量，用于消息读游标断言。
   *
   * @param c 领域请求上下文，包含用户及请求参数
   * @return 本方法计算、读取或保存后返回的数值；单位和含义见方法说明
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  long unread(Client c) throws Exception { // 读取测试用户未读数量，用于消息读游标断言。
     return data(c,"GET","/messages/overview",null,200).path("unreadChats").asLong(); }

  @Test void messagesAreGroupedIdempotentlyPagedAndReadIsolatedPerMember() throws Exception { // 群聊建群、发送幂等、历史分页、成员已读与越权隔离。
    befriend();
    var created=data(s,"POST","/messages/groups",obj("name","高数冲刺小组","memberIds",arr(peer)),200);
    String group=created.path("id").asText();
    assertEquals(2,created.path("memberCount").asInt());
    request(o,"POST","/messages/groups",obj("name","陌生群","memberIds",arr(peer)),403);
    String client=id();
    var first=data(s,"POST","/messages/groups/"+group+"/messages",obj("clientId",client,"content","群公告：今晚八点"),200);
    assertEquals(first,data(s,"POST","/messages/groups/"+group+"/messages",obj("clientId",client,"content","群公告：今晚八点"),200));
    request(s,"POST","/messages/groups/"+group+"/messages",obj("clientId",client,"content","不同内容"),409);
    long firstId=first.path("id").asLong();
    var second=data(p,"POST","/messages/groups/"+group+"/messages",obj("clientId",id(),"content","收到"),200);
    long secondId=second.path("id").asLong();
    assertEquals(1,data(s,"GET","/messages/groups",null,200).path("items").get(0).path("unread").asInt());
    assertEquals(1,unread(s),"群聊发送者不把自己发的消息算未读");
    assertEquals(1,unread(p),"私聊与群聊未读汇总都计入总未读");
    var page=data(p,"GET","/messages/groups/"+group+"/messages?limit=1",null,200);
    assertTrue(page.path("hasMore").asBoolean());
    assertEquals(secondId,page.path("items").get(0).path("id").asLong());
    assertEquals(firstId,data(p,"GET","/messages/groups/"+group+"/messages?before="+secondId+"&limit=1",null,200).path("items").get(0).path("id").asLong());
    data(p,"POST","/messages/groups/"+group+"/read",obj("lastReadId",firstId),200);
    assertEquals(0,unread(p),"读取最早一条后，发送者自己的历史消息不再算未读");
    var read=data(p,"POST","/messages/groups/"+group+"/read",obj("lastReadId",secondId),200);
    assertEquals(0,read.path("unread").asInt());
    assertEquals(0,unread(p));
    assertEquals("v1:",jdbc.queryForObject("SELECT content FROM message_group_messages WHERE id=?",String.class,firstId).substring(0,3));
    request(o,"GET","/messages/groups/"+group+"/messages",null,404);
    request(o,"POST","/messages/groups/"+group+"/messages",obj("clientId",id(),"content","越权"),404);
    assertEquals(1,data(s,"GET","/messages/groups",null,200).path("items").size());
    assertEquals(0,data(o,"GET","/messages/groups",null,200).path("items").size());
  }
  /**
   * 验证好友关系需接收方确认，解除后同时清空双方聊天记录和已读游标。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Test void friendshipRequiresRecipientVerificationAndDeletesHistoryAfterRemoval() throws Exception { // 验证好友关系需接收方确认，解除后同时清空双方聊天记录和已读游标。
    request(s,"POST","/messages/chats/"+peer,obj("clientId",id(),"content","陌生消息"),403);
    String request=apply(s,peer);
    assertEquals(request,apply(s,peer));
    request(p,"POST","/messages/requests",obj("userId",student),409);
    request(s,"POST","/messages/requests/"+request+"/respond",obj("accept",true),404);
    request(o,"POST","/messages/requests/"+request+"/respond",obj("accept",true),404);
    assertEquals(1,data(p,"GET","/messages/overview",null,200).path("pendingRequests").asInt());
    data(p,"POST","/messages/requests/"+request+"/respond",obj("accept",false),200);
    String renewed=apply(s,peer);assertNotEquals(request,renewed);
    data(p,"POST","/messages/requests/"+renewed+"/respond",obj("accept",true),200);
    assertEquals(peer,data(s,"GET","/messages/friends",null,200).path("items").get(0).path("id").asText());
    var sent=send(s,peer,id(),"历史记录应删除");
    data(p,"POST","/messages/chats/"+student+"/read",obj("lastReadId",sent.path("id").asLong()),200);
    assertEquals(1,messages.conversations(peer).size());
    assertNotNull(messages.readPosition(peer,student));
    data(p,"DELETE","/messages/friends/"+student,null,200);
    assertEquals(0,data(s,"GET","/messages/friends",null,200).path("items").size());
    assertEquals(0,data(s,"GET","/messages/conversations",null,200).path("items").size());
    assertEquals(0,data(p,"GET","/messages/conversations",null,200).path("items").size());
    assertEquals(0,unread(p));
    request(s,"GET","/messages/chats/"+peer,null,404);
    request(p,"GET","/messages/chats/"+student,null,404);
    assertTrue(messages.history(student,peer,Long.MAX_VALUE,100).isEmpty());
    assertNull(messages.readPosition(student,peer));
    assertNull(messages.readPosition(peer,student));
    request(s,"POST","/messages/chats/"+peer,obj("clientId",id(),"content","已删除"),403);
    request(o,"GET","/messages/chats/"+student,null,404);
    befriend();
    assertTrue(data(s,"GET","/messages/chats/"+peer,null,200).path("items").isEmpty());
    assertTrue(data(p,"GET","/messages/chats/"+student,null,200).path("items").isEmpty());
  }
  /**
   * 验证聊天持久化、幂等和分页生效，已读只能推进到实际展示的消息。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Test void messagesArePersistentIdempotentPagedAndReadOnlyThroughDisplayedCursor() throws Exception { // 验证聊天持久化、幂等和分页生效，已读只能推进到实际展示的消息。
    befriend();
    String client=id();var first=send(s,peer,client,"你好 😊\n一起复习");
    assertEquals(first,send(s,peer,client,"你好 😊\n一起复习"));
    request(s,"POST","/messages/chats/"+peer,obj("clientId",client,"content","不同内容"),409);
    long firstId=first.path("id").asLong();
    var second=send(s,peer,id(),"第二条");long secondId=second.path("id").asLong();
    assertEquals(2,unread(p));
    var page=data(p,"GET","/messages/chats/"+student+"?limit=1",null,200);
    assertTrue(page.path("hasMore").asBoolean());assertEquals(secondId,page.path("items").get(0).path("id").asLong());
    assertEquals(firstId,data(p,"GET","/messages/chats/"+student+"?before="+secondId+"&limit=1",null,200).path("items").get(0).path("id").asLong());
    data(p,"POST","/messages/chats/"+student+"/read",obj("lastReadId",firstId),200);assertEquals(1,unread(p));
    data(p,"POST","/messages/chats/"+student+"/read",obj("lastReadId",secondId),200);assertEquals(0,unread(p));
    data(p,"POST","/messages/chats/"+student+"/read",obj("lastReadId",firstId),200);assertEquals(0,unread(p));
    assertEquals(secondId,data(s,"GET","/messages/chats/"+peer,null,200).path("peerReadId").asLong());
    request(o,"POST","/messages/chats/"+student+"/read",obj("lastReadId",firstId),404);
    assertEquals(1,data(s,"GET","/messages/conversations",null,200).path("items").size());
    assertEquals(0,data(o,"GET","/messages/conversations",null,200).path("items").size());
    assertEquals(2,messages.history(student,peer,Long.MAX_VALUE,100).size());
  }
  /**
   * 为测试用户调整角色，验证现有凭证和订阅失效。
   *
   * @param submission 学生作业提交记录
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  JsonNode assign(boolean submission) throws Exception { // 为测试用户调整角色，验证现有凭证和订阅失效。
    data(s,"POST","/teaching/teachers/"+teacher,null,200);
    return data(t,"POST","/teacher/tasks",obj("studentId",student,"title","数学专项练习","description","完成并提交",
        "deadline",Instant.now().plusSeconds(3600).toString(),"requiresSubmission",submission),201);
  }
  /**
   * 验证发布、提交和批改可产生教学通知，且不依赖双方好友关系。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Test void teachingNoticesCoverAssignmentSubmissionAndGradingWithoutFriendship() throws Exception { // 验证发布、提交和批改可产生教学通知，且不依赖双方好友关系。
    var task=assign(true);String taskId=task.path("id").asText();
    var assigned=data(s,"GET","/messages/notices",null,200).path("items").get(0);
    assertEquals("task.assigned",assigned.path("kind").asText());
    request(o,"POST","/messages/notices/"+assigned.path("id").asLong()+"/read",null,404);
    data(s,"POST","/teaching/tasks/"+taskId+"/submission",obj("version",1,"content","我的解题过程"),201);
    request(s,"POST","/teaching/tasks/"+taskId+"/submission",obj("version",1,"content","重复提交"),409);
    var submitted=data(t,"GET","/messages/notices",null,200).path("items");assertEquals(1,submitted.size());
    assertEquals("task.submitted",submitted.get(0).path("kind").asText());
    data(t,"PATCH","/teacher/tasks/"+taskId+"/grade",obj("version",2,"score",95,"feedback","继续保持"),200);
    var graded=data(s,"GET","/messages/notices?limit=1",null,200);assertTrue(graded.path("hasMore").asBoolean());
    assertEquals("task.graded",graded.path("items").get(0).path("kind").asText());
    assertEquals(2,data(s,"GET","/messages/overview",null,200).path("unreadNotices").asInt());
    data(s,"POST","/messages/notices/read-all",null,200);
    assertEquals(0,data(s,"GET","/messages/overview",null,200).path("unreadNotices").asInt());
    assertTrue(data(s,"GET","/messages/notices",null,200).path("items").get(0).path("read").asBoolean());
    long readId=data(s,"GET","/messages/notices",null,200).path("items").get(0).path("id").asLong();
    data(s,"POST","/messages/notices/"+readId+"/read",null,200);
    data(s,"POST","/messages/notices/"+readId+"/read",null,200);
    assertEquals(0,data(s,"GET","/messages/overview",null,200).path("unreadNotices").asInt());
    assertEquals(0,data(s,"GET","/messages/friends",null,200).path("items").size());
  }
  /**
   * 验证教学任务完成和取消都会通知另一方。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Test void completionAndCancellationAlsoNotifyOtherParty() throws Exception { // 验证教学任务完成和取消都会通知另一方。
    var completed=assign(false);
    data(s,"PATCH","/teaching/tasks/"+completed.path("id").asText()+"/complete",obj("version",1),200);
    assertEquals("task.completed",data(t,"GET","/messages/notices",null,200).path("items").get(0).path("kind").asText());
    var cancelled=assign(false);
    data(t,"PATCH","/teacher/tasks/"+cancelled.path("id").asText()+"/cancel",obj("version",1),200);
    assertEquals("task.cancelled",data(s,"GET","/messages/notices",null,200).path("items").get(0).path("kind").asText());
  }
  /**
   * 验证搜索结果不暴露邮箱，输入和认证检查仍生效。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Test void searchDoesNotExposeEmailAndValidationAndAuthenticationAreEnforced() throws Exception { // 验证搜索结果不暴露邮箱，输入和认证检查仍生效。
    var found=data(s,"GET","/messages/users?q="+teacher+"@example.test",null,200).path("items");
    assertEquals(teacher,found.get(0).path("id").asText());assertFalse(found.get(0).has("email"));
    assertEquals(0,data(s,"GET","/messages/users?q=msg_",null,200).path("items").size());
    request(s,"POST","/messages/requests",obj("userId",student),422);
    request(s,"POST","/messages/requests",obj("userId",peer,"senderId",outsider),400);
    request(s,"POST","/messages/chats/"+peer,obj("clientId",id(),"content","x".repeat(2001)),400);
    request(s,"GET","/messages/chats/"+peer+"?limit=101",null,400);
    request(s,"GET","/messages/chats/"+peer+"?before=broken",null,400);
    request(s,"GET","/messages/overview?unknown=1",null,400);
    request(new Client(),"GET","/messages/overview",null,401);
    var noCsrf=new Client();noCsrf.cookie=s.cookie;
    request(noCsrf,"POST","/messages/requests",obj("userId",peer),403);
    roles.revoke(teacher,"TEACHER");request(t,"GET","/messages/overview",null,403);
  }
  /**
   * 验证消息、好友申请与教学通知以 v1: 密文落库，同时接口仍返回明文。
   *
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Test void messagingTextsAreCiphertextAtRestButPlaintextOnApi() throws Exception { // 验证文本字段落库加密而 API 返回明文。
    befriend();
    String content="落库加密检查 😊";
    var sent=send(s,peer,id(),content);
    String stored=jdbc.queryForObject("SELECT content FROM message_chat_records WHERE id=?",String.class,sent.path("id").asLong());
    assertNotNull(stored);assertTrue(stored.startsWith("v1:"),stored);
    assertEquals(content,data(s,"GET","/messages/chats/"+peer,null,200).path("items").get(0).path("content").asText());
    String greeting=jdbc.queryForObject("SELECT greeting FROM message_friend_requests WHERE sender_id=? ORDER BY updated_at DESC LIMIT 1",String.class,student);
    assertTrue(greeting.startsWith("v1:"),greeting);
    assertEquals("一起学习吧",data(s,"GET","/messages/requests",null,200).path("items").get(0).path("greeting").asText());
    assign(false);
    String title=jdbc.queryForObject("SELECT title FROM message_teaching_notices WHERE owner_id=? ORDER BY id DESC LIMIT 1",String.class,student);
    assertTrue(title.startsWith("v1:"),title);
    assertEquals("数学专项练习",data(s,"GET","/messages/notices",null,200).path("items").get(0).path("title").asText().replace("新任务：",""));
  }
}
