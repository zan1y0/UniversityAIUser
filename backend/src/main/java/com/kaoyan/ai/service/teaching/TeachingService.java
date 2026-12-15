/**
 * 文件说明：师生教学业务服务，通过方法权限和关系归属检查管理班级、任务、作业、附件及评分，并生成教学通知。
 */
package com.kaoyan.ai.service.teaching;

import static com.kaoyan.ai.common.Jsons.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.kaoyan.ai.common.ApiException;
import com.kaoyan.ai.infrastructure.storage.StorageBackend;
import com.kaoyan.ai.persistence.entity.TaskAttachment;
import com.kaoyan.ai.persistence.entity.TaskAttachmentFile;
import com.kaoyan.ai.persistence.entity.TeachingClass;
import com.kaoyan.ai.persistence.entity.TeachingSubmission;
import com.kaoyan.ai.persistence.entity.TeachingTask;
import com.kaoyan.ai.persistence.entity.UserAccount;
import com.kaoyan.ai.persistence.mapper.TeachingMapper;
import com.kaoyan.ai.persistence.repository.RecordRepository;
import com.kaoyan.ai.service.analytics.AnalyticsService;
import com.kaoyan.ai.service.auth.PermissionService;
import com.kaoyan.ai.service.dispatch.DomainContext;
import com.kaoyan.ai.service.event.EventService;
import com.kaoyan.ai.service.messaging.MessagingService;
import java.io.IOException;
import java.time.*;
import java.util.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

/**
 * 师生教学业务服务，通过方法权限和关系归属检查管理班级、任务、作业、附件及评分，并生成教学通知。
 * <p>调用方式：由接口执行器、Controller 或其他业务组件调用；带权限、事务和调度注解的方法以对应注解为执行边界。</p>
 * <p>主要协作依赖：{@code TeachingMapper mapper}；{@code RecordRepository records}；{@code AnalyticsService analytics}；{@code PermissionService permissions}；{@code EventService events}；{@code MessagingService messages}。</p>
 */
@Service
public class TeachingService {
  private static final int MAX_TASK_ATTACHMENTS = 3;
  private static final int MAX_TASK_ATTACHMENT_BYTES = 2 * 1024 * 1024;
  /** 表单直传的作业附件上限。 */
  private static final long MAX_DIRECT_SUBMISSION_BYTES = 10L * 1024 * 1024;
  /** 经分片上传引用的作业附件上限，与分片会话总量一致。 */
  private static final long MAX_SUBMISSION_BYTES = 300L * 1024 * 1024;
  /**
   * 作业附件下载结果，组合文件名称、存储键及存量行里的实际二进制内容。
   * <p>数据约定：storageKey 非空时从存储后端流式读取，bytes 只用于迁移前的历史行。</p>
   *
   * @param fileName 附件下载时展示的文件名
   * @param storageKey 存储键，历史行为空
   * @param bytes 历史行里的文件字节，存储行为空数组
   */
  public record SubmissionFile(String fileName, String storageKey, byte[] bytes) {}
  /**
   * 任务附件下载结果，组合文件名、内容类型、存储键与存量字节。
   * <p>数据约定：storageKey 非空时从存储后端流式读取，bytes 只用于迁移前的历史行。</p>
   *
   * @param fileName 附件下载时展示的文件名
   * @param contentType 附件内容类型
   * @param storageKey 存储键，历史行为空
   * @param bytes 历史行里的文件字节，存储行为空数组
   */
  public record TaskAttachmentDownload(String fileName, String contentType, String storageKey,
      byte[] bytes) {}
  /**
   * 一次教学发布的共享上下文，供批量任务关联同一发布和创建时间。
   * <p>数据约定：这是不可变数据载体，构造后通过同名访问器读取各字段；业务校验由构造器或使用方负责。</p>
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param title 任务、通知或页面标题
   * @param description 调用方传入的 {@code description}（类型 {@code String}），参与本方法说明的处理流程
   * @param deadline 任务或考试截止时间
   * @param createdAt 记录创建时间
   * @param requiresSubmission 调用方传入的 {@code requiresSubmission}（类型 {@code boolean}），参与本方法说明的处理流程
   * @param assignment 老师下发的作业内容，可为空
   */
  private record Publication(String id, String title, String description, String deadline, String createdAt,
      boolean requiresSubmission, String assignment) {}
  private record TaskAttachmentInput(String fileName, String contentType, byte[] content, String fileId) {}
  private final TeachingMapper mapper;
  private final RecordRepository records;
  private final AnalyticsService analytics;
  private final PermissionService permissions;
  private final EventService events;
  private final MessagingService messages;
  private final StorageBackend storage;

  /**
   * 创建TeachingService实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
   *
   * @param mapper 当前组件使用的 MyBatis 映射接口
   * @param records 通用 JSON 业务记录仓储
   * @param analytics 学习统计服务
   * @param permissions 角色权限服务或待处理权限集合
   * @param events 持久化事件发布和 SSE 推送服务
   * @param messages 站内消息业务服务
   * @param storage 二进制存储后端，教学附件不再写库
   */
  public TeachingService(TeachingMapper mapper, RecordRepository records,
      AnalyticsService analytics, PermissionService permissions, EventService events,
      MessagingService messages, StorageBackend storage) { // 初始化TeachingService，保存依赖或初始数据。
    this.mapper=mapper; this.records=records; this.analytics=analytics; this.permissions=permissions;
    this.events = events;
    this.messages = messages;
    this.storage = storage;
  }

  /**
   * 列出可选指导老师并标记当前学生已建立的指导关系。
   * <p>权限前置条件：{@code hasAuthority('student:teacher:manage')}，由 Spring 方法安全拦截器在执行前检查。</p>
   *
   * @param student 学生用户 ID，参与任务归属和教学关系检查
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  @PreAuthorize("hasAuthority('student:teacher:manage')")
  public JsonNode teachers(String student) { // 列出可选指导老师并标记当前学生已建立的指导关系。
    var connected=mapper.connectedTeachers(student);
    return obj("items",mapper.teachers().stream().map(t->obj("id",t.id(),"displayName",t.displayName(),
        "connected",connected.contains(t.id()))).toList());
  }

  /**
   * 禁止用户把自己设为指导老师，锁定学生并在目标具备教师角色时建立、恢复或取消指导关系。
   * <p>权限前置条件：{@code hasAuthority('student:teacher:manage')}，由 Spring 方法安全拦截器在执行前检查。</p>
   * <p>事务边界：在 Spring 管理的事务中执行，具体回滚规则以注解和异常类型为准。</p>
   *
   * @param student 学生用户 ID，参与任务归属和教学关系检查
   * @param teacher 老师用户 ID，参与教学归属和师生关系检查
   * @param active 是否建立或启用指导关系
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  @Transactional
  @PreAuthorize("hasAuthority('student:teacher:manage')")
  public JsonNode connect(String student,String teacher,boolean active) { // 禁止用户把自己设为指导老师，锁定学生并在目标具备教师角色时建立、恢复或取消指导关系。
    require(!student.equals(teacher),"不能将自己设为指导老师");
    records.lockOwner(student);
    if(active) {
      permissions.requireRole(teacher,"TEACHER");
      if (mapper.hasRelationRow(teacher, student)) mapper.activate(teacher, student);
      else mapper.connect(teacher, student);
    } else mapper.disconnect(teacher,student);
    return obj("teacherId",teacher,"connected",active);
  }

  /**
   * 返回当前老师可管理的学生列表，访问范围由 Mapper 关联查询限制。
   * <p>权限前置条件：{@code hasAuthority('teacher:student:list')}，由 Spring 方法安全拦截器在执行前检查。</p>
   *
   * @param teacher 老师用户 ID，参与教学归属和师生关系检查
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  @PreAuthorize("hasAuthority('teacher:student:list')")
  public JsonNode students(String teacher) { // 返回当前老师可管理的学生列表，访问范围由 Mapper 关联查询限制。
    return studentList(mapper.students(teacher));
  }

  /**
   * 先验证班级属于当前老师，再返回该班学生，避免越权读取其他班级。
   * <p>权限前置条件：{@code hasAuthority('teacher:student:list')}，由 Spring 方法安全拦截器在执行前检查。</p>
   *
   * @param teacher 老师用户 ID，参与教学归属和师生关系检查
   * @param classId 教学班级 ID
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  @PreAuthorize("hasAuthority('teacher:student:list')")
  public JsonNode classRoster(String teacher, String classId) { // 先验证班级属于当前老师，再返回该班学生，避免越权读取其他班级。
    if (!mapper.ownsClass(classId, teacher)) throw ApiException.missing();
    return studentList(mapper.classStudents(classId));
  }

  /**
   * 将学生账号映射为最小展示字段，避免在教学列表中返回密码等账号私有信息。
   *
   * @param students 接收教学任务的学生集合
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  private JsonNode studentList(List<UserAccount> students) { // 将学生账号映射为最小展示字段，避免在教学列表中返回密码等账号私有信息。
    return obj("items", students.stream().map(s -> obj("id", s.id(), "displayName", s.displayName(),
        "loginName", s.loginName())).toList());
  }

  /**
   * 读取当前老师创建的班级并组织班级展示响应。
   * <p>权限前置条件：{@code hasAuthority('teacher:class:manage')}，由 Spring 方法安全拦截器在执行前检查。</p>
   *
   * @param teacher 老师用户 ID，参与教学归属和师生关系检查
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  @PreAuthorize("hasAuthority('teacher:class:manage')")
  public JsonNode teacherClasses(String teacher) { // 读取当前老师创建的班级并组织班级展示响应。
    return classes(mapper.teacherClasses(teacher));
  }

  /**
   * 读取当前学生加入的班级及相关展示信息。
   * <p>权限前置条件：{@code hasAuthority('student:class:manage')}，由 Spring 方法安全拦截器在执行前检查。</p>
   *
   * @param student 学生用户 ID，参与任务归属和教学关系检查
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  @PreAuthorize("hasAuthority('student:class:manage')")
  public JsonNode studentClasses(String student) { // 读取当前学生加入的班级及相关展示信息。
    return classes(mapper.studentClasses(student));
  }

  /**
   * 将班级行映射为班级标识、班级码、老师名称和人数等接口字段。
   *
   * @param classes 接收教学任务的班级集合
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  private JsonNode classes(List<TeachingClass> classes) { // 将班级行映射为班级标识、班级码、老师名称和人数等接口字段。
    return obj("items", classes.stream().map(c -> obj("id", c.id(), "name", c.name(),
        "code", c.code(), "teacherName", c.teacherName(), "memberCount", c.memberCount())).toList());
  }

  /**
   * 校验班级名称并创建属于当前老师的班级，班级码冲突时返回明确业务错误。
   * <p>权限前置条件：{@code hasAuthority('teacher:class:manage')}，由 Spring 方法安全拦截器在执行前检查。</p>
   * <p>事务边界：在 Spring 管理的事务中执行，具体回滚规则以注解和异常类型为准。</p>
   * <p>业务拒绝：CLASS_CODE_EXISTS：该班级编号已被使用。</p>
   *
   * @param teacher 老师用户 ID，参与教学归属和师生关系检查
   * @param teacher 老师用户 ID，用于校验 fileId 是否属于本人
   * @param body 请求正文或待写入的业务 JSON
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  @Transactional
  @PreAuthorize("hasAuthority('teacher:class:manage')")
  public JsonNode createClass(String teacher, JsonNode body) { // 校验班级名称并创建属于当前老师的班级，班级码冲突时返回明确业务错误。
    String name = body.path("name").asText().trim();
    require(!name.isEmpty(), "请输入班级名称");
    String code = body.path("code").asText().toUpperCase(Locale.ROOT);
    var classroom = new TeachingClass(id(), teacher, code, name, null, 0);
    try {
      mapper.insertClass(classroom);
    } catch (DuplicateKeyException e) {
      throw new ApiException(409, "CLASS_CODE_EXISTS", "该班级编号已被使用");
    }
    return obj("id", classroom.id());
  }

  /**
   * 按班级码锁定班级，禁止老师加入自己的班级，确认老师角色后创建必要关系和学生成员记录。
   * <p>权限前置条件：{@code hasAuthority('student:class:manage')}，由 Spring 方法安全拦截器在执行前检查。</p>
   * <p>事务边界：在 Spring 管理的事务中执行，具体回滚规则以注解和异常类型为准。</p>
   *
   * @param student 学生用户 ID，参与任务归属和教学关系检查
   * @param code 业务错误码或待验证编码
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  @Transactional(isolation = Isolation.READ_COMMITTED)
  @PreAuthorize("hasAuthority('student:class:manage')")
  public JsonNode joinClass(String student, String code) { // 按班级码锁定班级，禁止老师加入自己的班级，确认老师角色后创建必要关系和学生成员记录。
    var classroom = mapper.lockClassByCode(code.toUpperCase(Locale.ROOT));
    if (classroom == null) throw ApiException.missing();
    String teacher = classroom.teacherId();
    require(!student.equals(teacher), "不能加入自己创建的班级");
    permissions.requireRole(teacher, "TEACHER");
    records.lockOwner(student);
    if (!mapper.hasRelationRow(teacher, student)) mapper.insertRelationAnchor(teacher, student);
    if (!mapper.classMember(classroom.id(), student)) mapper.joinClass(classroom.id(), student);
    return obj("id", classroom.id());
  }

  /**
   * 锁定班级与学生归属后删除成员关系，不存在的成员关系按资源不存在处理。
   * <p>权限前置条件：{@code hasAuthority('student:class:manage')}，由 Spring 方法安全拦截器在执行前检查。</p>
   * <p>事务边界：在 Spring 管理的事务中执行，具体回滚规则以注解和异常类型为准。</p>
   *
   * @param student 学生用户 ID，参与任务归属和教学关系检查
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  @Transactional
  @PreAuthorize("hasAuthority('student:class:manage')")
  public JsonNode leaveClass(String student, String id) { // 锁定班级与学生归属后删除成员关系，不存在的成员关系按资源不存在处理。
    if (mapper.lockClassById(id) == null) throw ApiException.missing();
    records.lockOwner(student);
    if (mapper.leaveClass(id, student) == 0) throw ApiException.missing();
    return obj("id", id);
  }

  /**
   * 核对师生指导或教学关系后，以目标学生归属读取学习统计，避免教师读取任意学生数据。
   * <p>权限前置条件：{@code hasAuthority('teacher:analytics:read')}，由 Spring 方法安全拦截器在执行前检查。</p>
   * <p>事务边界：只读事务，用于保持本次读取的一致视图。</p>
   *
   * @param teacher 老师用户 ID，参与教学归属和师生关系检查
   * @param student 学生用户 ID，参与任务归属和教学关系检查
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  @PreAuthorize("hasAuthority('teacher:analytics:read')")
  @Transactional(readOnly=true)
  public JsonNode summary(String teacher,String student) { // 核对师生指导或教学关系后，以目标学生归属读取学习统计，避免教师读取任意学生数据。
    related(teacher,student);
    var to=today(); var from=to.minusDays(6);
    JsonNode statistics=analytics.execute("op072",new DomainContext(student,Map.of(),
        obj("from",from.toString(),"to",to.toString(),"timezone","Asia/Shanghai"),obj()));
    int total=0,completed=0;
    for(var plan:records.list("plans",student))for(var task:plan.path("tasks")) {
      total++;if(task.path("status").asText().equals("completed"))completed++;
    }
    var scores=records.list("exam_results",student).stream()
        .filter(e->e.path("scoringStatus").asText().equals("completed"))
        .map(e->obj("id",e.path("id"),"totalScore",e.path("totalScore"))).toList();
    return obj("studentId",student,"statistics",statistics,"planTaskCount",total,
        "completedPlanTaskCount",completed,"examScores",scores);
  }

  /**
   * 读取当前老师发布的教学任务并转换为接口视图。
   * <p>权限前置条件：{@code hasAuthority('teacher:task:read')}，由 Spring 方法安全拦截器在执行前检查。</p>
   *
   * @param teacher 老师用户 ID，参与教学归属和师生关系检查
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  @PreAuthorize("hasAuthority('teacher:task:read')")
  public JsonNode teacherTasks(String teacher) { // 读取当前老师发布的教学任务并转换为接口视图。
    var assets = new HashMap<String, ObjectNode>();
    return obj("items",mapper.teacherTasks(teacher).stream()
        .filter(t->mapper.related(t.teacherId(),t.studentId())==1).map(t->view(t,assets)).toList());
  }

  /**
   * 读取当前学生收到且可访问的教学任务并转换为接口视图。
   * <p>权限前置条件：{@code hasAuthority('student:task:read')}，由 Spring 方法安全拦截器在执行前检查。</p>
   *
   * @param student 学生用户 ID，参与任务归属和教学关系检查
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  @PreAuthorize("hasAuthority('student:task:read')")
  public JsonNode studentTasks(String student) { // 读取当前学生收到且可访问的教学任务并转换为接口视图。
    var assets = new HashMap<String, ObjectNode>();
    return obj("items",mapper.studentTasks(student).stream()
        .filter(t->mapper.related(t.teacherId(),t.studentId())==1).map(t->view(t,assets)).toList());
  }

  /**
   * 校验指导关系及任务输入，为老师指定的学生创建教学任务。
   * <p>权限前置条件：{@code hasAuthority('teacher:task:create')}，由 Spring 方法安全拦截器在执行前检查。</p>
   * <p>事务边界：在 Spring 管理的事务中执行，具体回滚规则以注解和异常类型为准。</p>
   *
   * @param teacher 老师用户 ID，参与教学归属和师生关系检查
   * @param body 请求正文或待写入的业务 JSON
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  @Transactional
  @PreAuthorize("hasAuthority('teacher:task:create')")
  public JsonNode create(String teacher,JsonNode body) { // 校验指导关系及任务输入，为老师指定的学生创建教学任务。
    String student=body.path("studentId").asText();
    records.lockOwner(student); related(teacher,student);
    return view(createTask(teacher, student, null, publish(teacher, body)));
  }

  /**
   * 确认班级属于当前老师，向符合条件的班级成员发布同一教学任务。
   * <p>权限前置条件：{@code hasAuthority('teacher:task:create')}，由 Spring 方法安全拦截器在执行前检查。</p>
   * <p>事务边界：在 Spring 管理的事务中执行，具体回滚规则以注解和异常类型为准。</p>
   *
   * @param teacher 老师用户 ID，参与教学归属和师生关系检查
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param body 请求正文或待写入的业务 JSON
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  @Transactional(isolation = Isolation.READ_COMMITTED)
  @PreAuthorize("hasAuthority('teacher:task:create')")
  public JsonNode publishToClass(String teacher, String id, JsonNode body) { // 确认班级属于当前老师，向符合条件的班级成员发布同一教学任务。
    var classroom = ownedClass(teacher, id);
    var students = mapper.classStudents(id);
    if (students.isEmpty()) throw ApiException.state("班级暂无学生，无法发布任务");
    var publication = publish(teacher, body);
    for (var student : students) createTask(teacher, student.id(), classroom, publication);
    return obj("assignedCount", students.size());
  }

  /**
   * 核对多个接收班级和学生范围，创建一次发布对应的任务集合并处理重复接收者。
   * <p>权限前置条件：{@code hasAuthority('teacher:task:create')}，由 Spring 方法安全拦截器在执行前检查。</p>
   * <p>事务边界：在 Spring 管理的事务中执行，具体回滚规则以注解和异常类型为准。</p>
   * <p>业务拒绝：VALIDATION_FAILED：同一个班级只能选择一次。</p>
   *
   * @param teacher 老师用户 ID，参与教学归属和师生关系检查
   * @param body 请求正文或待写入的业务 JSON
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  @Transactional(isolation = Isolation.READ_COMMITTED)
  @PreAuthorize("hasAuthority('teacher:task:create')")
  public JsonNode publishBatch(String teacher, JsonNode body) { // 核对多个接收班级和学生范围，创建一次发布对应的任务集合并处理重复接收者。
    var classes = new TreeMap<String, JsonNode>();
    for (var target : body.path("classes")) {
      if (classes.put(target.path("classId").asText(), target) != null)
        throw new ApiException(422, "VALIDATION_FAILED", "同一个班级只能选择一次");
    }
    var publication = publish(teacher, body);
    var assignedToClass = new HashSet<String>();
    int count = 0;
    for (var target : classes.entrySet()) {
      var classroom = ownedClass(teacher, target.getKey());
      var roster = mapper.classStudents(classroom.id()).stream().map(UserAccount::id).toList();
      var selected = new ArrayList<String>();
      if (target.getValue().has("studentIds")) {
        target.getValue().path("studentIds").forEach(student -> selected.add(student.asText()));
        if (!new HashSet<>(roster).containsAll(selected)) throw ApiException.state("班级成员已变化，请刷新后重新选择");
      } else selected.addAll(roster);
      if (selected.isEmpty()) throw ApiException.state(classroom.name() + "暂无可分配的学生");
      for (String student : selected) {
        createTask(teacher, student, classroom, publication);
        assignedToClass.add(student);
        count++;
      }
    }
    var individual = new TreeSet<String>();
    body.path("studentIds").forEach(student -> individual.add(student.asText()));
    individual.removeAll(assignedToClass);
    for (String student : individual) {
      records.lockOwner(student);
      related(teacher, student);
      createTask(teacher, student, null, publication);
      count++;
    }
    require(count > 0, "请选择发布对象");
    return obj("assignedCount", count);
  }

  /**
   * 锁定并核对班级所属老师，缺失或不属于当前老师时拒绝访问。
   *
   * @param teacher 老师用户 ID，参与教学归属和师生关系检查
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @return 处理得到的 {@code TeachingClass} 对象，供调用链后续步骤使用
   */
  private TeachingClass ownedClass(String teacher, String id) { // 锁定并核对班级所属老师，缺失或不属于当前老师时拒绝访问。
    var classroom = mapper.lockClassById(id);
    if (classroom == null || !classroom.teacherId().equals(teacher)) throw ApiException.missing();
    return classroom;
  }

  /**
   * 创建教学发布记录，为接收学生生成任务并关联同一次发布。
   * <p>业务拒绝：VALIDATION_FAILED：截止时间格式不正确。</p>
   *
   * @param teacher 老师用户 ID，参与教学归属和师生关系检查
   * @param body 请求正文或待写入的业务 JSON
   * @return 处理得到的 {@code Publication} 对象，供调用链后续步骤使用
   */
  private Publication publish(String teacher, JsonNode body) { // 创建教学发布记录，为接收学生生成任务并关联同一次发布。
    String title = body.path("title").asText().trim();
    require(!title.isBlank(), "请输入任务标题");
    Instant deadline;
    try { deadline = Instant.parse(body.path("deadline").asText()); }
    catch (DateTimeException e) { throw new ApiException(422,"VALIDATION_FAILED","截止时间格式不正确"); }
    require(deadline.isAfter(Instant.now()), "截止时间必须晚于当前时间");
    String assignment = body.path("assignment").asText("").trim();
    require(assignment.length() <= 5000, "作业内容不能超过 5000 字");
    var attachments = attachmentInputs(teacher, body);
    var publication = new Publication(id(), title, body.path("description").asText().trim(), deadline.toString(),
        now(), body.path("requiresSubmission").asBoolean(), assignment.isEmpty() ? null : assignment);
    mapper.insertPublication(publication.id(), teacher, publication.createdAt(), publication.assignment());
    for (var attachment : attachments) {
      // 附件统一落存储，库里只留键与小字段：Base64 直接写，fileId 则从已上传文件复制一份。
      String attachmentId = id();
      String storageKey = "teaching/tasks/" + attachmentId;
      int size = attachment.content().length;
      try {
        if (attachment.fileId() == null) {
          storage.put(storageKey, attachment.content());
        } else {
          var meta = records.get("files", attachment.fileId(), teacher);
          try (var input = storage.open(attachment.fileId())) {
            storage.put(storageKey, input);
          }
          size = (int) meta.path("sizeBytes").asLong();
        }
      } catch (IOException e) {
        throw new ApiException(500, "INTERNAL_ERROR", "附件保存失败");
      }
      mapper.insertTaskAttachment(attachmentId, publication.id(), attachment.fileName(),
          attachment.contentType(), size, new byte[0], storageKey);
    }
    return publication;
  }

  /**
   * 解析发布请求里的作业附件，校验数量、文件名与大小，并把 Base64 内容解码为字节。
   * <p>业务拒绝：VALIDATION_FAILED：附件数量或文件名不合法；INVALID_REQUEST：附件内容无法解码。
   *
   * @param body 请求正文或待写入的业务 JSON
   * @return 已解码的附件列表，未携带附件时为空列表
   */
  private List<TaskAttachmentInput> attachmentInputs(String teacher, JsonNode body) { // 解析发布请求里的作业附件：fileId 走引用，其余按 Base64 解码并校验大小。
    var node = body.path("attachments");
    if (!node.isArray() || node.isEmpty()) return List.of();
    require(node.size() <= MAX_TASK_ATTACHMENTS, "作业附件最多 " + MAX_TASK_ATTACHMENTS + " 个");
    var inputs = new ArrayList<TaskAttachmentInput>();
    for (var item : node) {
      String fileName = item.path("fileName").asText("").trim();
      require(!fileName.isEmpty() && fileName.length() <= 255, "附件文件名不合法");
      String contentType = item.path("contentType").asText("").trim();
      require(!contentType.isEmpty() && contentType.length() <= 120, "附件类型不合法");
      String fileId = item.path("fileId").asText("").trim();
      if (!fileId.isEmpty()) {
        // 已上传过的文件走引用，不占请求体，体量上限与分片上传一致。
        var meta = records.get("files", fileId, teacher);
        long bytes = meta.path("sizeBytes").asLong();
        require(bytes > 0 && bytes <= MAX_SUBMISSION_BYTES, "单个附件不能超过 300 MiB");
        inputs.add(new TaskAttachmentInput(fileName, contentType, new byte[0], fileId));
        continue;
      }
      byte[] content;
      try { content = Base64.getDecoder().decode(item.path("data").asText("")); }
      catch (IllegalArgumentException e) { throw new ApiException(400, "INVALID_REQUEST", "附件内容无法解码"); }
      require(content.length > 0, "附件不能为空");
      require(content.length <= MAX_TASK_ATTACHMENT_BYTES, "单个附件不能超过 2 MiB");
      inputs.add(new TaskAttachmentInput(fileName, contentType, content, null));
    }
    return inputs;
  }

  /**
   * 创建单个学生的任务记录，补充版本、状态和时间，并生成相关教学通知。
   *
   * @param teacher 老师用户 ID，参与教学归属和师生关系检查
   * @param student 学生用户 ID，参与任务归属和教学关系检查
   * @param classroom 已读取的班级记录
   * @param publication 本次批量任务共享的教学发布上下文
   * @return 处理得到的 {@code TeachingTask} 对象，供调用链后续步骤使用
   */
  private TeachingTask createTask(String teacher, String student, TeachingClass classroom, Publication publication) { // 创建单个学生的任务记录，补充版本、状态和时间，并生成相关教学通知。
    var task = new TeachingTask(id(), teacher, student, publication.title(), publication.description(),
        publication.deadline(), "pending", 1, publication.createdAt(), null, classroom == null ? null : classroom.id(),
        publication.requiresSubmission(), publication.id());
    mapper.insertTask(task);
    String eventId = events.publish(student, TeachingNotice.TYPE, task.id(), task.version(), obj("taskId", task.id()));
    events.notify(student, TeachingNotice.TYPE, task.id(), TeachingNotice.title(task.title()),
        TeachingNotice.content(classroom == null ? null : classroom.name(),
            classroom == null ? null : classroom.code(), task.deadline()), eventId);
    messages.notifyTask(student, teacher, task.id(), "task.assigned", "新任务：" + task.title(),
        "老师发布了新的学习任务：" + task.title() + "。截止时间：" + task.deadline());
    return task;
  }

  /**
   * 确认任务属于当前学生且状态允许后完成任务，更新状态并通知老师。
   * <p>权限前置条件：{@code hasAuthority('student:task:complete')}，由 Spring 方法安全拦截器在执行前检查。</p>
   * <p>事务边界：在 Spring 管理的事务中执行，具体回滚规则以注解和异常类型为准。</p>
   *
   * @param student 学生用户 ID，参与任务归属和教学关系检查
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param version 调用方期望的资源版本或当前认证版本，供并发或登录有效性检查
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  @Transactional(isolation = Isolation.READ_COMMITTED)
  @PreAuthorize("hasAuthority('student:task:complete')")
  public JsonNode complete(String student,String id,int version) { // 确认任务属于当前学生且状态允许后完成任务，更新状态并通知老师。
    var task=owned(id,student,false);
    if (task.requiresSubmission()) throw ApiException.state("请提交作业");
    transition(task, version, "pending", "completed", now());
    messages.notifyTask(task.teacherId(), student, id, "task.completed", "学生完成任务", "学生已完成：" + task.title());
    return view(mapper.task(id));
  }

  /**
   * 确认任务属于当前老师且状态允许后取消任务，并通知接收学生。
   * <p>权限前置条件：{@code hasAuthority('teacher:task:cancel')}，由 Spring 方法安全拦截器在执行前检查。</p>
   * <p>事务边界：在 Spring 管理的事务中执行，具体回滚规则以注解和异常类型为准。</p>
   *
   * @param teacher 老师用户 ID，参与教学归属和师生关系检查
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param version 调用方期望的资源版本或当前认证版本，供并发或登录有效性检查
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  @Transactional(isolation = Isolation.READ_COMMITTED)
  @PreAuthorize("hasAuthority('teacher:task:cancel')")
  public JsonNode cancel(String teacher,String id,int version) { // 确认任务属于当前老师且状态允许后取消任务，并通知接收学生。
    var task=owned(id,teacher,true);
    transition(task, version, "pending", "cancelled", null);
    messages.notifyTask(task.studentId(), teacher, id, "task.cancelled", "任务已取消", "老师取消了任务：" + task.title());
    return view(mapper.task(id));
  }

  /**
   * 校验学生任务归属和提交内容，在允许提交的状态下保存作业。
   * <p>权限前置条件：{@code hasAuthority('student:task:submit')}，由 Spring 方法安全拦截器在执行前检查。</p>
   * <p>事务边界：在 Spring 管理的事务中执行，具体回滚规则以注解和异常类型为准。</p>
   *
   * @param student 学生用户 ID，参与任务归属和教学关系检查
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param body 请求正文或待写入的业务 JSON
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  @Transactional(isolation = Isolation.READ_COMMITTED)
  @PreAuthorize("hasAuthority('student:task:submit')")
  public JsonNode submit(String student, String id, JsonNode body) { // 校验学生任务归属和提交内容，在允许提交的状态下保存作业。
    var task = owned(id, student, false);
    String content = body.path("content").asText().trim();
    require(!content.isEmpty(), "请输入作业内容");
    saveSubmission(task, body.path("version").asInt(), content);
    return view(mapper.task(id));
  }

  /**
   * 校验学生任务权限及附件约束，读取文件字节并保存带附件的作业提交。
   * <p>权限前置条件：{@code hasAuthority('student:task:submit')}，由 Spring 方法安全拦截器在执行前检查。</p>
   * <p>事务边界：在 Spring 管理的事务中执行，具体回滚规则以注解和异常类型为准。</p>
   *
   * @param student 学生用户 ID，参与任务归属和教学关系检查
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param version 调用方期望的资源版本或当前认证版本，供并发或登录有效性检查
   * @param content 聊天、作业或通知的正文内容
   * @param file 上传的文件对象；大文件请改用 fileId
   * @param fileId 已通过分片上传或单次上传得到、属于当前学生的文件 ID
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   * @throws IOException 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Transactional(isolation = Isolation.READ_COMMITTED)
  @PreAuthorize("hasAuthority('student:task:submit')")
  public JsonNode submitAttachment(String student, String id, int version, String content, MultipartFile file,
      String fileId) throws IOException { // 校验学生任务权限及附件约束，把附件写存储后登记带附件的作业提交。
    var task = owned(id, student, false);
    require(version > 0 && content.length() <= 5000, "作业版本或正文长度不正确");
    // 附件统一落到教学目录：库里只留存储键，file_content 存空字节以兼容 NOT NULL 的历史表结构。
    String storageKey = "teaching/submissions/" + id;
    String name;
    int size;
    if (file != null && !file.isEmpty()) {
      // 表单直传仍限 10 MiB；更大的文件由前端先走分片上传，再用 fileId 引用。
      require(file.getSize() <= MAX_DIRECT_SUBMISSION_BYTES, "附件不能为空且不能超过 10 MiB");
      name = safeName(file.getOriginalFilename());
      size = (int) file.getSize();
      try (var input = file.getInputStream()) {
        storage.put(storageKey, input);
      }
    } else if (fileId != null && !fileId.isBlank()) {
      var meta = records.get("files", fileId, student);
      long bytes = meta.path("sizeBytes").asLong();
      require(bytes > 0 && bytes <= MAX_SUBMISSION_BYTES, "附件不能为空且不能超过 300 MiB");
      String original = meta.path("originalName").asText("");
      name = safeName(original.isBlank() ? fileId : original);
      size = (int) bytes;
      // 复制而不是引用：学生之后删掉自己的文件记录也不会让作业附件失效。
      try (var input = storage.open(fileId)) {
        storage.put(storageKey, input);
      }
    } else {
      throw new ApiException(400, "INVALID_REQUEST", "请选择作业附件");
    }
    require(!name.isBlank() && name.length() <= 255 && !name.equals(".") && !name.equals(".."), "附件名称无效");
    saveSubmission(task, version, content.trim());
    mapper.insertAttachment(id, name, size, new byte[0], storageKey);
    return view(mapper.task(id));
  }

  /**
   * 去掉路径与控制字符后返回可安全回显的文件名。
   *
   * @param raw 客户端提交的原始文件名
   * @return 清洗后的文件名，可能为空串
   */
  private String safeName(String raw) { // 清洗客户端文件名。
    String name = Objects.toString(raw, "").replace('\\', '/');
    name = name.substring(name.lastIndexOf('/') + 1).replaceAll("\\p{Cntrl}", "").trim();
    return name;
  }

  /**
   * 统一保存或更新作业提交及附件，并关联任务状态和教学通知。
   *
   * @param task 当前学习或教学任务
   * @param version 调用方期望的资源版本或当前认证版本，供并发或登录有效性检查
   * @param content 聊天、作业或通知的正文内容
   */
  private void saveSubmission(TeachingTask task, int version, String content) { // 统一保存或更新作业提交及附件，并关联任务状态和教学通知。
    if (!task.requiresSubmission()) throw ApiException.state("该任务无需提交作业");
    transition(task, version, "pending", "submitted", null);
    mapper.insertSubmission(new TeachingSubmission(task.id(), content, now(), null, null, null));
    messages.notifyTask(task.teacherId(), task.studentId(), task.id(), "task.submitted", "收到学生作业", "学生提交了作业：" + task.title());
  }

  /**
   * 先核对任务及附件访问权限，再取得文件元信息和字节，供老师或学生下载。
   * <p>权限前置条件：{@code hasAnyAuthority('teacher:task:read', 'student:task:read')}，由 Spring 方法安全拦截器在执行前检查。</p>
   * <p>事务边界：只读事务，用于保持本次读取的一致视图。</p>
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param teacher 老师用户 ID，参与教学归属和师生关系检查
   * @return 处理得到的 {@code SubmissionFile} 对象，供调用链后续步骤使用
   */
  @Transactional(readOnly = true)
  @PreAuthorize("hasAnyAuthority('teacher:task:read', 'student:task:read')")
  public SubmissionFile downloadAttachment(String user, String id, boolean teacher) { // 先核对任务及附件访问权限，再取得文件元信息和读取入口，供老师或学生下载。
    var task = taskForOwner(id, user, teacher);
    requireAccess(task);
    var metadata = mapper.attachment(id);
    if (metadata == null) throw ApiException.missing();
    String storageKey = mapper.attachmentStorageKey(id);
    // 历史行没有存储键，只能继续读库里的字节；新行返回空数组，由控制器流式读取。
    byte[] legacy = storageKey == null ? mapper.attachmentContent(id).bytes() : new byte[0];
    return new SubmissionFile(metadata.fileName(), storageKey, legacy);
  }

  /**
   * 核对任务属于当前老师并具备有效教学关系后保存评分与反馈，并通知学生。
   * <p>权限前置条件：{@code hasAuthority('teacher:task:grade')}，由 Spring 方法安全拦截器在执行前检查。</p>
   * <p>事务边界：在 Spring 管理的事务中执行，具体回滚规则以注解和异常类型为准。</p>
   *
   * @param teacher 老师用户 ID，参与教学归属和师生关系检查
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param body 请求正文或待写入的业务 JSON
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  @Transactional(isolation = Isolation.READ_COMMITTED)
  @PreAuthorize("hasAuthority('teacher:task:grade')")
  public JsonNode grade(String teacher, String id, JsonNode body) { // 核对任务属于当前老师并具备有效教学关系后保存评分与反馈，并通知学生。
    var task = owned(id, teacher, true);
    String gradedAt = now();
    transition(task, body.path("version").asInt(), "submitted", "graded", gradedAt);
    if (mapper.gradeSubmission(new TeachingSubmission(id, null, null, body.path("score").asInt(),
        body.path("feedback").asText().trim(), gradedAt)) != 1)
      throw ApiException.state("该作业无法评分");
    messages.notifyTask(task.studentId(), teacher, id, "task.graded", "作业已批改", task.title() + "，得分：" + body.path("score").asInt());
    return view(mapper.task(id));
  }

  /**
   * 读取任务并确认当前用户是该任务的老师或学生，避免只按任务 ID 越权访问。
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param user 当前用户或记录所属用户的 ID
   * @param teacher 老师用户 ID，参与教学归属和师生关系检查
   * @return 处理得到的 {@code TeachingTask} 对象，供调用链后续步骤使用
   */
  private TeachingTask owned(String id,String user,boolean teacher) { // 读取任务并确认当前用户是该任务的老师或学生，避免只按任务 ID 越权访问。
    var task = taskForOwner(id, user, teacher);
    records.lockOwner(task.studentId());
    requireAccess(task);
    return task;
  }
  /**
   * 根据访问方身份读取所属任务，并复用任务存在性和归属检查。
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param user 当前用户或记录所属用户的 ID
   * @param teacher 老师用户 ID，参与教学归属和师生关系检查
   * @return 处理得到的 {@code TeachingTask} 对象，供调用链后续步骤使用
   */
  private TeachingTask taskForOwner(String id, String user, boolean teacher) { // 根据访问方身份读取所属任务，并复用任务存在性和归属检查。
    var task=mapper.task(id);
    if(task==null || !(teacher?task.teacherId():task.studentId()).equals(user))throw ApiException.missing();
    return task;
  }
  /**
   * 检查任务关联班级或指导关系仍有效，学生已退出等情形拒绝继续访问。
   * <p>业务拒绝：FORBIDDEN：该学生已退出此任务所属班级。</p>
   *
   * @param task 当前学习或教学任务
   */
  private void requireAccess(TeachingTask task) { // 检查任务关联班级或指导关系仍有效，学生已退出等情形拒绝继续访问。
    related(task.teacherId(),task.studentId());
    if (task.classId() != null && !mapper.classMember(task.classId(), task.studentId()))
      throw new ApiException(403, "FORBIDDEN", "该学生已退出此任务所属班级");
  }
  /**
   * 通过期望版本和状态执行教学任务迁移，避免并发请求覆盖任务状态。
   * <p>业务拒绝：VERSION_CONFLICT：任务状态或版本已变化，请刷新。</p>
   *
   * @param task 当前学习或教学任务
   * @param version 调用方期望的资源版本或当前认证版本，供并发或登录有效性检查
   * @param from 统计或筛选的起始日期
   * @param status HTTP 状态码或业务状态值，具体类型见签名
   * @param completedAt 业务完成时间
   */
  private void transition(TeachingTask task, int version, String from, String status, String completedAt) { // 通过期望版本和状态执行教学任务迁移，避免并发请求覆盖任务状态。
    if(mapper.transition(task.id(),task.teacherId(),task.studentId(),version,from,status,completedAt)!=1)
      throw new ApiException(409,"VERSION_CONFLICT","任务状态或版本已变化，请刷新");
  }
  /**
   * 核对老师与学生存在有效指导或班级关系，无有效授权关系时返回 403。
   * <p>业务拒绝：FORBIDDEN：该学生尚未授权你作为指导老师。</p>
   *
   * @param teacher 老师用户 ID，参与教学归属和师生关系检查
   * @param student 学生用户 ID，参与任务归属和教学关系检查
   */
  private void related(String teacher,String student) { // 核对老师与学生存在有效指导或班级关系，无有效授权关系时返回 403。
    if(mapper.related(teacher,student)!=1)
      throw new ApiException(403,"FORBIDDEN","该学生尚未授权你作为指导老师");
  }
  /**
   * 将任务及作业状态组合为接口视图，按约定输出任务、提交和批改信息。
   *
   * @param t 参与处理的题目、任务或目录记录
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  private ObjectNode view(TeachingTask t) { // 将任务及作业状态组合为接口视图，按约定输出任务、提交和批改信息。
    return view(t, new HashMap<>());
  }

  /**
   * 将任务及作业状态组合为接口视图，并按发布记录缓存共享的作业内容与附件。
   *
   * @param t 参与处理的题目、任务或目录记录
   * @param assets 本次查询内按发布记录缓存的作业内容与附件
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  private ObjectNode view(TeachingTask t, Map<String, ObjectNode> assets) { // 将任务及作业状态组合为接口视图，并按发布记录缓存共享的作业内容与附件。
    TeachingSubmission submission = Set.of("submitted", "graded").contains(t.status()) ? mapper.submission(t.id()) : null;
    JsonNode submissionView = submission == null ? null : MAPPER.valueToTree(submission);
    if (submissionView instanceof ObjectNode node) node.set("attachment", MAPPER.valueToTree(mapper.attachment(t.id())));
    ObjectNode shared = assets.computeIfAbsent(t.publicationId(), this::publicationAssets);
    return obj("id",t.id(),"teacherId",t.teacherId(),"studentId",t.studentId(),"title",t.title(),
        "description",t.description(),"deadline",t.deadline(),"status",t.status(),"version",t.version(),
        "createdAt",t.createdAt(),"completedAt",t.completedAt(),"classId",t.classId(),
        "requiresSubmission",t.requiresSubmission(),"submission",submissionView,"publicationId",t.publicationId(),
        "assignment",shared.get("assignment"),"attachments",shared.get("attachments"));
  }

  /**
   * 读取一次发布共享的作业内容与附件元信息。
   *
   * @param publicationId 教学发布记录 ID，可为空
   * @return 包含 assignment 与 attachments 两个字段的节点
   */
  private ObjectNode publicationAssets(String publicationId) { // 读取一次发布共享的作业内容与附件元信息。
    if (publicationId == null) return obj("assignment", (String) null, "attachments", arr());
    return obj("assignment", mapper.publicationAssignment(publicationId),
        "attachments", MAPPER.valueToTree(mapper.taskAttachments(publicationId)));
  }

  /**
   * 校验任务归属后读取老师随任务下发的附件内容。
   * <p>业务拒绝：FORBIDDEN：非任务所属学生或老师；NOT_FOUND：附件不存在或不属于该任务。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param taskId 教学任务 ID
   * @param attachmentId 附件 ID
   * @return 附件文件名、内容类型与字节内容
   */
  public TaskAttachmentDownload taskAttachment(String user, String taskId, String attachmentId) { // 校验任务归属后返回老师随任务下发附件的读取入口。
    var task = mapper.task(taskId);
    if (task == null) throw ApiException.missing();
    boolean teacher = task.teacherId().equals(user);
    if (!teacher && !task.studentId().equals(user)) throw new ApiException(403, "FORBIDDEN", "无权查看该任务附件");
    if (teacher && mapper.related(task.teacherId(), task.studentId()) != 1) throw ApiException.missing();
    boolean owned = mapper.taskAttachments(task.publicationId()).stream().anyMatch(a -> a.id().equals(attachmentId));
    if (!owned) throw ApiException.missing();
    var file = mapper.taskAttachmentFile(attachmentId);
    if (file == null) throw ApiException.missing();
    String storageKey = mapper.taskAttachmentStorageKey(attachmentId);
    byte[] legacy = storageKey == null ? file.bytes() : new byte[0];
    return new TaskAttachmentDownload(file.fileName(), file.contentType(), storageKey, legacy);
  }
}
