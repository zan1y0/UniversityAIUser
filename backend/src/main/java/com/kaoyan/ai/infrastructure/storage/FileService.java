/**
 * 文件说明：文件存储服务，校验上传类型、大小及音频时长，持久化文件信息，并按用户归属提供读取和下载。
 */
package com.kaoyan.ai.infrastructure.storage;

import static com.kaoyan.ai.common.util.Jsons.*;

import com.fasterxml.jackson.databind.node.*;
import com.kaoyan.ai.common.exception.ApiException;
import com.kaoyan.ai.repository.record.RecordRepository;
import com.kaoyan.ai.service.auth.SessionService;
import jakarta.servlet.http.HttpServletRequest;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import javax.sound.sampled.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

/**
 * 文件存储服务，校验上传类型、大小及音频时长，持久化文件信息，并按用户归属提供读取和下载。
 * <p>主要协作依赖：{@code RecordRepository db}；{@code SessionService sessions}；{@code Path directory}；{@code com.kaoyan.ai.web.contract.ContractRegistry contract}；{@code AudioInspector audio}。</p>
 */
@Service
public class FileService {
  private final RecordRepository db;
  private final SessionService sessions;
  private final Path directory;
  private final com.kaoyan.ai.web.contract.ContractRegistry contract;
  private final AudioInspector audio;

  /**
   * 创建FileService实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
   *
   * @param db 业务持久化访问组件
   * @param sessions 请求身份和会话辅助服务
   * @param contract OpenAPI 契约注册及校验组件
   * @param audio 待转写音频及其内容信息
   * @param directory 文件存储根目录
   * @throws IOException 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  public FileService(
      RecordRepository db,
      SessionService sessions,
      com.kaoyan.ai.web.contract.ContractRegistry contract,
      AudioInspector audio,
      @Value("${app.files-directory}") String directory)
      throws IOException { // 初始化FileService，保存依赖或初始数据。
    this.db = db;
    this.sessions = sessions;
    this.contract = contract;
    this.audio = audio;
    this.directory = Path.of(directory).toAbsolutePath().normalize();
    Files.createDirectories(this.directory);
  }

  /**
   * 根据文件标识和存储配置解析本地文件位置，供文件读写使用。
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @return 处理得到的 {@code Path} 对象，供调用链后续步骤使用
   */
  private Path location(String id) { // 根据文件标识和存储配置解析本地文件位置，供文件读写使用。
    try {
      UUID.fromString(id);
    } catch (Exception e) {
      throw ApiException.missing();
    }
    Path p = directory.resolve(id).normalize();
    if (!p.startsWith(directory)) throw ApiException.missing();
    return p;
  }

  /**
   * 校验用户归属及文件用途后返回文件元信息。
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param user 当前用户或记录所属用户的 ID
   * @param purpose 文件或验证码的业务用途，防止跨用途复用
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  public ObjectNode metadata(String id, String user, String purpose) { // 校验用户归属及文件用途后返回文件元信息。
    ObjectNode f = db.get("files", id, user);
    require(purpose == null || f.path("purpose").asText().equals(purpose), "文件用途不匹配");
    return f;
  }

  /**
   * 检查文件归属与用途并读取实际二进制内容，供模型及下载处理使用。
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param user 当前用户或记录所属用户的 ID
   * @param purpose 文件或验证码的业务用途，防止跨用途复用
   * @return 处理得到的 {@code byte[]} 对象，供调用链后续步骤使用
   */
  public byte[] bytes(String id, String user, String purpose) { // 检查文件归属与用途并读取实际二进制内容，供模型及下载处理使用。
    metadata(id, user, purpose);
    try {
      return Files.readAllBytes(location(id));
    } catch (IOException e) {
      throw ApiException.missing();
    }
  }

  /**
   * 处理聊天附件上传，复用文件大小、内容类型及用户归属校验。
   * <p>事务边界：在 Spring 管理的事务中执行，具体回滚规则以注解和异常类型为准。</p>
   *
   * @param file 上传的文件对象
   * @param r 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   * @throws IOException 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  @Transactional
  public ResponseEntity<?> uploadChatAttachment(MultipartFile file, HttpServletRequest r) throws IOException { // 处理聊天附件上传，复用文件大小、内容类型及用户归属校验。
    String user = sessions.user(r);
    require(file.getSize() > 0 && file.getSize() <= 10485760, "附件不能为空且不能超过10MiB");
    String fid = id();
    var meta = obj("id", fid, "purpose", "chatAttachment", "mimeType", "application/octet-stream",
        "sizeBytes", file.getSize(), "durationSeconds", null, "createdAt", now());
    try (var input = file.getInputStream()) {
      Files.copy(input, location(fid));
    } catch (IOException e) {
      Files.deleteIfExists(location(fid));
      throw e;
    }
    try {
      db.create("files", fid, user, meta);
    } catch (RuntimeException e) {
      Files.deleteIfExists(location(fid));
      throw e;
    }
    return ResponseEntity.status(201).body(obj("code", "OK", "message", "附件已上传",
        "data", obj("id", fid), "traceId", r.getAttribute("traceId")));
  }

  /**
   * 按用途校验文件大小、真实内容和音频时长，保存文件及元信息并返回上传结果。
   * <p>事务边界：在 Spring 管理的事务中执行，具体回滚规则以注解和异常类型为准。</p>
   * <p>业务拒绝：INTERNAL_ERROR：文件保存失败。</p>
   *
   * @param file 上传的文件对象
   * @param purpose 文件或验证码的业务用途，防止跨用途复用
   * @param r 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  @Transactional
  public ResponseEntity<?> upload(MultipartFile file, String purpose, HttpServletRequest r) { // 按用途校验文件大小、真实内容和音频时长，保存文件及元信息并返回上传结果。
    String user = sessions.user(r);
    require(Set.of("qaImage", "avatarAudio", "interviewAudio").contains(purpose), "文件用途不合法");
    require(file.getSize() > 0 && file.getSize() <= 10485760, "文件不能为空且不能超过10MiB");
    try {
      byte[] bytes = file.getBytes();
      String actual = detect(bytes);
      require(actual != null && actual.equals(file.getContentType()), "文件内容与声明的 MIME 类型不匹配");
      require(purpose.equals("qaImage") == actual.startsWith("image/"), "文件类型不符合当前用途");
      Double duration = null;
      if (actual.startsWith("audio/")) duration = audio.duration(bytes, actual);
      String fid = id();
      ObjectNode n =
          obj(
              "id",
              fid,
              "purpose",
              purpose,
              "mimeType",
              actual,
              "sizeBytes",
              bytes.length,
              "durationSeconds",
              duration,
              "createdAt",
              now());
      db.create("files", fid, user, n);
      Files.write(location(fid), bytes, StandardOpenOption.CREATE_NEW);
      return ResponseEntity.status(201)
          .body(
              obj(
                  "code",
                  "OK",
                  "message",
                  "上传成功",
                  "data",
                  n,
                  "traceId",
                  r.getAttribute("traceId")));
    } catch (IOException e) {
      throw new ApiException(500, "INTERNAL_ERROR", "文件保存失败");
    }
  }

  /**
   * 核对请求用户拥有文件后构造下载响应，设置内容类型和文件相关响应头。
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param r 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  public ResponseEntity<?> download(String id, HttpServletRequest r) { // 核对请求用户拥有文件后构造下载响应，设置内容类型和文件相关响应头。
    contract.query("op007", r);
    contract.request(
        "op007", com.fasterxml.jackson.databind.node.NullNode.instance, Map.of("id", id), r);
    String user = sessions.user(r);
    ObjectNode meta = metadata(id, user, null);
    return ResponseEntity.ok()
        .contentType(MediaType.parseMediaType(meta.path("mimeType").asText()))
        .header("Content-Disposition", "attachment; filename=\"" + id + "\"")
        .body(bytes(id, user, null));
  }

  /**
   * 校验归属后删除文件及相关元信息，避免操作其他用户文件。
   * <p>业务拒绝：INTERNAL_ERROR：文件删除失败。</p>
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param user 当前用户或记录所属用户的 ID
   */
  public void delete(String id, String user) { // 校验归属后删除文件及相关元信息，避免操作其他用户文件。
    metadata(id, user, null);
    for (ObjectNode c : db.list("job_commands", user))
      if (c.path("body").toString().contains(id)) {
        ObjectNode job = db.get("jobs", c.path("jobId").asText(), user);
        if (Set.of("queued", "running").contains(job.path("status").asText()))
          throw ApiException.state("文件仍在任务中使用，请先停止任务");
      }
    try {
      Files.deleteIfExists(location(id));
      db.delete("files", id, user);
    } catch (IOException e) {
      throw new ApiException(500, "INTERNAL_ERROR", "文件删除失败");
    }
  }

  /**
   * 根据实际文件内容识别允许的媒体类型，避免仅信任客户端扩展名或 MIME。
   *
   * @param b 需要识别或上传的文件字节
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   */
  private String detect(byte[] b) { // 根据实际文件内容识别允许的媒体类型，避免仅信任客户端扩展名或 MIME。
    if (b.length < 12) return null;
    if ((b[0] & 255) == 0xff && (b[1] & 255) == 0xd8 && (b[2] & 255) == 0xff) return "image/jpeg";
    if (Arrays.equals(Arrays.copyOf(b, 8), new byte[] {(byte) 137, 80, 78, 71, 13, 10, 26, 10}))
      return "image/png";
    String h = new String(b, 0, 12, java.nio.charset.StandardCharsets.ISO_8859_1);
    if (h.startsWith("RIFF") && h.endsWith("WEBP")) return "image/webp";
    if (h.startsWith("RIFF") && h.endsWith("WAVE")) return "audio/wav";
    if (h.startsWith("OggS")) return "audio/ogg";
    if (h.startsWith("ID3") || ((b[0] & 255) == 255 && (b[1] & 224) == 224)) return "audio/mpeg";
    if ((b[0] & 255) == 26 && (b[1] & 255) == 69 && (b[2] & 255) == 223 && (b[3] & 255) == 163)
      return "audio/webm";
    return null;
  }
}
