package com.kaoyan.ai.service.teaching;

import static com.kaoyan.ai.common.util.Jsons.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.kaoyan.ai.model.teaching.dto.TaskAttachmentFile;
import java.io.IOException;
import java.time.*;
import java.util.*;
import org.springframework.web.multipart.MultipartFile;

/**
 * TeachingService 的业务服务契约，实现位于 impl 包。
 */
public interface TeachingService {

  public record SubmissionFile(String fileName, byte[] bytes) {}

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

    public JsonNode create(String teacher,JsonNode body);

    public JsonNode publishToClass(String teacher, String id, JsonNode body);

    public JsonNode publishBatch(String teacher, JsonNode body);

    public JsonNode complete(String student,String id,int version);

    public JsonNode cancel(String teacher,String id,int version);

    public JsonNode submit(String student, String id, JsonNode body);

    public JsonNode submitAttachment(String student, String id, int version, String content, MultipartFile file) throws IOException;

    public SubmissionFile downloadAttachment(String user, String id, boolean teacher);

    public JsonNode grade(String teacher, String id, JsonNode body);

  TaskAttachmentFile taskAttachment(String user, String taskId, String attachmentId);
}
