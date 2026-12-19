package com.kaoyan.ai.service.teaching;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import org.springframework.web.multipart.MultipartFile;

/**
 * TeachingService 的业务服务契约，实现位于 impl 包。
 */
public interface TeachingService {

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

    public JsonNode teachers(String student);

    public JsonNode connect(String student,String teacher,boolean active);

    public JsonNode students(String teacher);

    public JsonNode classRoster(String teacher, String classId);

    public JsonNode teacherClasses(String teacher);

    public JsonNode studentClasses(String student);

    public JsonNode createClass(String teacher, JsonNode body);

    public JsonNode joinClass(String student, String code);

    public JsonNode leaveClass(String student, String id);

    public JsonNode summary(String teacher,String student);

    public JsonNode teacherTasks(String teacher);

    public JsonNode studentTasks(String student);

    public JsonNode studentTask(String student, String id);

    public JsonNode create(String teacher,JsonNode body);

    public JsonNode publishToClass(String teacher, String id, JsonNode body);

    public JsonNode publishBatch(String teacher, JsonNode body);

    public JsonNode complete(String student,String id,int version);

    public JsonNode cancel(String teacher,String id,int version);

    public JsonNode submit(String student, String id, JsonNode body);

    public JsonNode submitAttachment(String student, String id, int version, String content, MultipartFile file, String fileId) throws IOException;

    public SubmissionFile downloadAttachment(String user, String id, boolean teacher);

    public JsonNode grade(String teacher, String id, JsonNode body);

  TaskAttachmentDownload taskAttachment(String user, String taskId, String attachmentId);
}
