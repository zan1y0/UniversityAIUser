/**
 * 文件说明：师生教学 MyBatis 接口，维护指导关系、班级成员、任务发布、作业和附件，并支持归属检查。
 */
package com.kaoyan.ai.mapper.teaching;

import com.kaoyan.ai.model.teaching.dto.projection.TaskAttachment;
import com.kaoyan.ai.model.teaching.dto.TaskAttachmentFile;
import com.kaoyan.ai.model.teaching.dto.projection.TeachingAttachment;
import com.kaoyan.ai.model.teaching.dto.TeachingAttachmentContent;
import com.kaoyan.ai.model.teaching.data.TeachingClass;
import com.kaoyan.ai.model.teaching.data.TeachingSubmission;
import com.kaoyan.ai.model.teaching.data.TeachingTask;
import com.kaoyan.ai.model.auth.data.UserAccount;
import java.util.List;
import org.apache.ibatis.annotations.Param;

/**
 * 师生教学 MyBatis 接口，维护指导关系、班级成员、任务发布、作业和附件，并支持归属检查。
 * <p>持久化实现：SQL 和结果映射定义在 {@code src/main/resources/mapper/teaching/TeachingMapper.xml}。 参数使用绑定方式传入；行锁和版本条件由具体语句决定。</p>
 */
@org.apache.ibatis.annotations.Mapper
public interface TeachingMapper {
  /**
   * 查询app_users、sys_user_roles记录。通过 SQL 限制结果数量或执行分页。
   *
   * @return 与 SQL 条件匹配的结果列表，无匹配记录时为空列表
   */
  List<UserAccount> teachers(); // 查询app_users、sys_user_roles记录。
  /**
   * 查询app_users、sys_user_roles、teacher_students、teaching_class_members记录。SQL 绑定条件或写入字段包含 teacher。
   *
   * @param teacher 老师用户 ID，参与教学归属和师生关系检查
   * @return 与 SQL 条件匹配的结果列表，无匹配记录时为空列表
   */
  List<UserAccount> students(@Param("teacher") String teacher); // 查询app_users、sys_user_roles、teacher_students、teaching_class_members记录。
  /**
   * 查询teacher_students记录。SQL 绑定条件或写入字段包含 student。
   *
   * @param student 学生用户 ID，参与任务归属和教学关系检查
   * @return 与 SQL 条件匹配的结果列表，无匹配记录时为空列表
   */
  List<String> connectedTeachers(@Param("student") String student); // 查询teacher_students记录。
  /**
   * 查询teacher_students、sys_user_roles、teaching_class_members、teaching_classes记录。SQL 绑定条件或写入字段包含 teacher、student。
   *
   * @param teacher 老师用户 ID，参与教学归属和师生关系检查
   * @param student 学生用户 ID，参与任务归属和教学关系检查
   * @return SQL 条件匹配的记录数量或计数结果
   */
  int related(@Param("teacher") String teacher, @Param("student") String student); // 查询teacher_students、sys_user_roles、teaching_class_members、teaching_classes记录。
  /**
   * 更新teacher_students记录。SQL 绑定条件或写入字段包含 teacher、student。
   *
   * @param teacher 老师用户 ID，参与教学归属和师生关系检查
   * @param student 学生用户 ID，参与任务归属和教学关系检查
   * @return 数据库实际受影响的行数，调用方据此检查写入或并发条件是否成立
   */
  int activate(@Param("teacher") String teacher, @Param("student") String student); // 更新teacher_students记录。
  /**
   * 写入teacher_students记录。SQL 绑定条件或写入字段包含 teacher、student。
   *
   * @param teacher 老师用户 ID，参与教学归属和师生关系检查
   * @param student 学生用户 ID，参与任务归属和教学关系检查
   * @return 数据库实际受影响的行数，调用方据此检查写入或并发条件是否成立
   */
  int connect(@Param("teacher") String teacher, @Param("student") String student); // 写入teacher_students记录。
  /**
   * 更新teacher_students记录。SQL 绑定条件或写入字段包含 teacher、student。
   *
   * @param teacher 老师用户 ID，参与教学归属和师生关系检查
   * @param student 学生用户 ID，参与任务归属和教学关系检查
   * @return 数据库实际受影响的行数，调用方据此检查写入或并发条件是否成立
   */
  int disconnect(@Param("teacher") String teacher, @Param("student") String student); // 更新teacher_students记录。
  /**
   * 查询teacher_students记录。SQL 绑定条件或写入字段包含 teacher、student。
   *
   * @param teacher 老师用户 ID，参与教学归属和师生关系检查
   * @param student 学生用户 ID，参与任务归属和教学关系检查
   * @return 对应检查是否满足；true 表示满足，false 表示不满足
   */
  boolean hasRelationRow(@Param("teacher") String teacher, @Param("student") String student); // 查询teacher_students记录。
  /**
   * 写入teaching_classes记录。SQL 绑定条件或写入字段包含 id、teacherId、code、name。
   *
   * @param teachingClass 班级数据记录
   */
  void insertClass(TeachingClass teachingClass); // 写入teaching_classes记录。
  /**
   * 查询teaching_classes记录。使用 FOR UPDATE 锁定行，必须在需要串行化的事务中调用。SQL 绑定条件或写入字段包含 code。
   *
   * @param code 业务错误码或待验证编码
   * @return SQL 查询或写入的返回值（{@code TeachingClass}）；未匹配时的空值由调用方按业务处理
   */
  TeachingClass lockClassByCode(@Param("code") String code); // 查询teaching_classes记录。
  /**
   * 查询teaching_classes记录。使用 FOR UPDATE 锁定行，必须在需要串行化的事务中调用。SQL 绑定条件或写入字段包含 id。
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @return SQL 查询或写入的返回值（{@code TeachingClass}）；未匹配时的空值由调用方按业务处理
   */
  TeachingClass lockClassById(@Param("id") String id); // 查询teaching_classes记录。
  /**
   * 查询对应业务表记录。SQL 绑定条件或写入字段包含 user。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @return 与 SQL 条件匹配的结果列表，无匹配记录时为空列表
   */
  List<TeachingClass> teacherClasses(@Param("user") String user); // 查询对应业务表记录。
  /**
   * 查询teaching_class_members记录。SQL 绑定条件或写入字段包含 user。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @return 与 SQL 条件匹配的结果列表，无匹配记录时为空列表
   */
  List<TeachingClass> studentClasses(@Param("user") String user); // 查询teaching_class_members记录。
  /**
   * 查询teaching_class_members、app_users、sys_user_roles记录。SQL 绑定条件或写入字段包含 id。
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @return 与 SQL 条件匹配的结果列表，无匹配记录时为空列表
   */
  List<UserAccount> classStudents(@Param("id") String id); // 查询teaching_class_members、app_users、sys_user_roles记录。
  /**
   * 查询teaching_classes记录。SQL 绑定条件或写入字段包含 id、teacher。
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param teacher 老师用户 ID，参与教学归属和师生关系检查
   * @return 对应检查是否满足；true 表示满足，false 表示不满足
   */
  boolean ownsClass(@Param("id") String id, @Param("teacher") String teacher); // 查询teaching_classes记录。
  /**
   * 查询teaching_class_members记录。SQL 绑定条件或写入字段包含 id、student。
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param student 学生用户 ID，参与任务归属和教学关系检查
   * @return 对应检查是否满足；true 表示满足，false 表示不满足
   */
  boolean classMember(@Param("id") String id, @Param("student") String student); // 查询teaching_class_members记录。
  /**
   * 写入teaching_class_members记录。SQL 绑定条件或写入字段包含 id、student。
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param student 学生用户 ID，参与任务归属和教学关系检查
   */
  void joinClass(@Param("id") String id, @Param("student") String student); // 写入teaching_class_members记录。
  /**
   * 删除teaching_class_members记录。SQL 绑定条件或写入字段包含 id、student。
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param student 学生用户 ID，参与任务归属和教学关系检查
   * @return 数据库实际受影响的行数，调用方据此检查写入或并发条件是否成立
   */
  int leaveClass(@Param("id") String id, @Param("student") String student); // 删除teaching_class_members记录。
  /**
   * 写入teacher_students记录。SQL 绑定条件或写入字段包含 teacher、student。
   *
   * @param teacher 老师用户 ID，参与教学归属和师生关系检查
   * @param student 学生用户 ID，参与任务归属和教学关系检查
   */
  void insertRelationAnchor(@Param("teacher") String teacher, @Param("student") String student); // 写入teacher_students记录。
  /**
   * 写入teaching_publications记录。SQL 绑定条件或写入字段包含 id、teacher、createdAt。
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param teacher 老师用户 ID，参与教学归属和师生关系检查
   * @param createdAt 记录创建时间
   */
  void insertPublication(@Param("id") String id, @Param("teacher") String teacher, @Param("createdAt") String createdAt,
      @Param("assignment") String assignment); // 写入teaching_publications记录。
  /**
   * 写入teaching_task_attachments记录。SQL 绑定条件或写入字段包含 id、publicationId、fileName、contentType、size、content、storageKey。
   *
   * @param id 附件 ID
   * @param publicationId 教学发布记录 ID
   * @param fileName 附件下载时展示的文件名
   * @param contentType 附件内容类型
   * @param size 文件大小，单位字节
   * @param content 附件字节内容，存储化后写空数组以兼容历史 NOT NULL 约束
   * @param storageKey 存储键，空表示历史行仍从库里读取
   */
  void insertTaskAttachment(@Param("id") String id, @Param("publicationId") String publicationId,
      @Param("fileName") String fileName, @Param("contentType") String contentType, @Param("size") int size,
      @Param("content") byte[] content, @Param("storageKey") String storageKey); // 写入teaching_task_attachments记录。
  /**
   * 查询teaching_task_attachments记录。SQL 绑定条件或写入字段包含 publicationId。
   *
   * @param publicationId 教学发布记录 ID
   * @return 与 SQL 条件匹配的结果列表，无匹配记录时为空列表
   */
  List<TaskAttachment> taskAttachments(@Param("publicationId") String publicationId); // 查询teaching_task_attachments记录。
  /**
   * 查询teaching_task_attachments记录。SQL 绑定条件或写入字段包含 id。
   *
   * @param id 附件 ID
   * @return SQL 查询或写入的返回值（{@code TaskAttachmentFile}）；未匹配时的空值由调用方按业务处理
   */
  TaskAttachmentFile taskAttachmentFile(@Param("id") String id); // 查询teaching_task_attachments记录。
  /**
   * 查询teaching_task_attachments记录的存储键。
   *
   * @param id 附件 ID
   * @return 存储键；历史行为 null
   */
  String taskAttachmentStorageKey(@Param("id") String id); // 查询教学任务附件的存储键。
  /**
   * 查询teaching_publications记录。SQL 绑定条件或写入字段包含 id。
   *
   * @param id 教学发布记录 ID
   * @return 该发布记录对应的作业内容，未设置时为空
   */
  String publicationAssignment(@Param("id") String id); // 查询teaching_publications记录。
  /**
   * 写入teaching_tasks记录。SQL 绑定条件或写入字段包含 id、teacherId、studentId、title、description、deadline、status、version、createdAt、completedAt、classId、requiresSubmission、publicationId。
   *
   * @param task 当前学习或教学任务
   * @return 数据库实际受影响的行数，调用方据此检查写入或并发条件是否成立
   */
  int insertTask(TeachingTask task); // 写入teaching_tasks记录。
  /**
   * 查询teaching_tasks记录。SQL 绑定条件或写入字段包含 id。
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @return SQL 查询或写入的返回值（{@code TeachingTask}）；未匹配时的空值由调用方按业务处理
   */
  TeachingTask task(@Param("id") String id); // 查询teaching_tasks记录。
  /**
   * 查询teaching_tasks记录。SQL 绑定条件或写入字段包含 user。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @return 与 SQL 条件匹配的结果列表，无匹配记录时为空列表
   */
  List<TeachingTask> teacherTasks(@Param("user") String user); // 查询teaching_tasks记录。
  /**
   * 查询teaching_tasks记录。SQL 绑定条件或写入字段包含 user。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @return 与 SQL 条件匹配的结果列表，无匹配记录时为空列表
   */
  List<TeachingTask> studentTasks(@Param("user") String user); // 查询teaching_tasks记录。
  /**
   * 查询teaching_submissions记录。SQL 绑定条件或写入字段包含 id。
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @return SQL 查询或写入的返回值（{@code TeachingSubmission}）；未匹配时的空值由调用方按业务处理
   */
  TeachingSubmission submission(@Param("id") String id); // 查询teaching_submissions记录。
  /**
   * 写入teaching_submissions记录。SQL 绑定条件或写入字段包含 taskId、content、submittedAt。
   *
   * @param submission 学生作业提交记录
   */
  void insertSubmission(TeachingSubmission submission); // 写入teaching_submissions记录。
  /**
   * 查询teaching_submission_attachments记录。SQL 绑定条件或写入字段包含 id。
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @return SQL 查询或写入的返回值（{@code TeachingAttachment}）；未匹配时的空值由调用方按业务处理
   */
  TeachingAttachment attachment(@Param("id") String id); // 查询teaching_submission_attachments记录。
  /**
   * 查询teaching_submission_attachments记录。SQL 绑定条件或写入字段包含 id。
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @return SQL 查询或写入的返回值（{@code TeachingAttachmentContent}）；未匹配时的空值由调用方按业务处理
   */
  TeachingAttachmentContent attachmentContent(@Param("id") String id); // 查询teaching_submission_attachments记录。
  /**
   * 查询teaching_submission_attachments记录的存储键。
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @return 存储键；历史行为 null
   */
  String attachmentStorageKey(@Param("id") String id); // 查询作业附件的存储键。
  /**
   * 写入teaching_submission_attachments记录。SQL 绑定条件或写入字段包含 id、fileName、size、content、storageKey。
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param fileName 附件下载时展示的文件名
   * @param size 分页或内容大小
   * @param content 聊天、作业或通知的正文内容，存储化后写空数组以兼容历史 NOT NULL 约束
   * @param storageKey 存储键，空表示历史行仍从库里读取
   */
  void insertAttachment(@Param("id") String id, @Param("fileName") String fileName,
      @Param("size") int size, @Param("content") byte[] content,
      @Param("storageKey") String storageKey); // 写入teaching_submission_attachments记录。
  /**
   * 更新teaching_submissions记录。SQL 绑定条件或写入字段包含 score、feedback、gradedAt、taskId。
   *
   * @param submission 学生作业提交记录
   * @return 数据库实际受影响的行数，调用方据此检查写入或并发条件是否成立
   */
  int gradeSubmission(TeachingSubmission submission); // 更新teaching_submissions记录。
  /**
   * 更新teaching_tasks记录。同步递增版本字段。SQL 绑定条件或写入字段包含 status、completedAt、id、teacher、student、from、version。
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param teacher 老师用户 ID，参与教学归属和师生关系检查
   * @param student 学生用户 ID，参与任务归属和教学关系检查
   * @param version 调用方期望的资源版本或当前认证版本，供并发或登录有效性检查
   * @param from 统计或筛选的起始日期
   * @param status HTTP 状态码或业务状态值，具体类型见签名
   * @param completedAt 业务完成时间
   * @return 数据库实际受影响的行数，调用方据此检查写入或并发条件是否成立
   */
  int transition(@Param("id") String id, @Param("teacher") String teacher, @Param("student") String student,
      @Param("version") int version, @Param("from") String from, @Param("status") String status,
      @Param("completedAt") String completedAt); // 更新teaching_tasks记录。
}
