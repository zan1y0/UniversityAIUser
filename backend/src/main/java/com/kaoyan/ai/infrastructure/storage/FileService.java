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
import java.net.URLEncoder;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import javax.sound.sampled.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.AbstractResource;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

/**
 * 文件存储服务，校验上传类型、大小及音频时长，持久化文件信息，并按用户归属提供读取和下载。
 * <p>主要协作依赖：{@code RecordRepository db}；{@code SessionService sessions}；{@code StorageBackend storage}；{@code com.kaoyan.ai.web.contract.ContractRegistry contract}；{@code AudioInspector audio}。</p>
 * <p>下载通道：默认由 Spring 流式写出并自行处理 Range/ETag；开启 X-Accel 后只回响应头，字节交给 Nginx 直发。</p>
 */
@Service
public class FileService {
  private static final long MAX_UPLOAD_BYTES = 10485760;
  private static final int MAX_NAME_LENGTH = 100;
  private static final String ACCEL_PREFIX = "/_protected/";
  private static final Map<String, String> EXTENSIONS =
      Map.of(
          "image/jpeg", ".jpg",
          "image/png", ".png",
          "image/webp", ".webp",
          "audio/wav", ".wav",
          "audio/mpeg", ".mp3",
          "audio/webm", ".webm",
          "audio/ogg", ".ogg");
  private final RecordRepository db;
  private final SessionService sessions;
  private final StorageBackend storage;
  private final com.kaoyan.ai.web.contract.ContractRegistry contract;
  private final AudioInspector audio;
  private final StorageDownload downloads;

  /**
   * 创建FileService实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
   *
   * @param db 业务持久化访问组件
   * @param sessions 请求身份和会话辅助服务
   * @param contract OpenAPI 契约注册及校验组件
   * @param audio 待转写音频及其内容信息
   * @param storage 二进制存储后端，本地磁盘或后续对象存储
   * @param downloads 下载响应构造器，统一 Range/ETag/X-Accel 语义
   */
  public FileService(
      RecordRepository db,
      SessionService sessions,
      com.kaoyan.ai.web.contract.ContractRegistry contract,
      AudioInspector audio,
      StorageBackend storage,
      StorageDownload downloads) { // 初始化FileService，保存依赖或初始数据。
    this.db = db;
    this.sessions = sessions;
    this.contract = contract;
    this.audio = audio;
    this.storage = storage;
    this.downloads = downloads;
  }

  /**
   * 校验文件标识格式，作为存储键使用。
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @return 可直接交给存储后端的存储键
   */
  private String key(String id) { // 校验文件标识格式，作为存储键使用。
    try {
      UUID.fromString(id);
    } catch (Exception e) {
      throw ApiException.missing();
    }
    return id;
  }

  /**
   * 把客户端文件名清洗为可安全回显的名称，去掉路径部分、控制字符并限制长度。
   *
   * @param file 上传的文件对象
   * @return 清洗后的文件名；原始名称缺失或清洗后为空时返回 null
   */
  private String originalName(MultipartFile file) { // 把客户端文件名清洗为可安全回显的名称。
    String raw = file.getOriginalFilename();
    if (raw == null) return null;
    int slash = Math.max(raw.lastIndexOf('/'), raw.lastIndexOf('\\'));
    if (slash >= 0) raw = raw.substring(slash + 1);
    StringBuilder builder = new StringBuilder();
    for (int i = 0; i < raw.length() && builder.length() < MAX_NAME_LENGTH; i++) {
      char ch = raw.charAt(i);
      if (ch < 0x20 || ch == 0x7f) continue;
      builder.append(ch);
    }
    String name = builder.toString().trim();
    return name.isEmpty() ? null : name;
  }

  /**
   * 按 MIME 类型推导扩展名，供缺少原始文件名时拼装下载名称。
   *
   * @param mimeType 文件的实际内容类型
   * @return 带点的扩展名；未知类型返回空字符串
   */
  private String extension(String mimeType) { // 按 MIME 类型推导扩展名。
    return EXTENSIONS.getOrDefault(mimeType, "");
  }


  /**
   * 尽力清理已写入但未能登记的文件，避免失败路径留下孤儿文件。
   *
   * @param id 文件资源标识
   */
  private void quietDelete(String id) { // 尽力清理已写入但未能登记的文件。
    try {
      storage.delete(key(id));
    } catch (IOException ignored) {
      // 清理失败不影响原始异常向上抛出，孤儿文件由后续清理任务处理。
    }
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
    try (InputStream input = storage.open(key(id))) {
      return input.readAllBytes();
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
    require(file.getSize() > 0 && file.getSize() <= MAX_UPLOAD_BYTES, "附件不能为空且不能超过10MiB");
    String fid = id();
    String name = originalName(file);
    var meta = obj("id", fid, "purpose", "chatAttachment", "mimeType", "application/octet-stream",
        "sizeBytes", file.getSize(), "durationSeconds", null, "originalName", name, "createdAt", now());
    try (var input = file.getInputStream()) {
      storage.put(key(fid), input);
    } catch (IOException e) {
      quietDelete(fid);
      throw e;
    }
    try {
      db.create("files", fid, user, meta);
    } catch (RuntimeException e) {
      quietDelete(fid);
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
  // 【答辩】文件安全校验入口：用途白名单、10MiB 限制、魔数识别真实 MIME、音频时长校验。
  @Transactional
  public ResponseEntity<?> upload(MultipartFile file, String purpose, HttpServletRequest r) { // 按用途校验文件大小、真实内容和音频时长，保存文件及元信息并返回上传结果。
    String user = sessions.user(r);
    require(Set.of("qaImage", "avatarAudio", "interviewAudio", "attachment").contains(purpose), "文件用途不合法");
    require(file.getSize() > 0 && file.getSize() <= MAX_UPLOAD_BYTES, "文件不能为空且不能超过10MiB");
    try {
      byte[] bytes = file.getBytes();
      // attachment 允许任意类型：媒体用途继续按真实字节校验，附件则尊重调用方声明的类型。
      boolean attachment = purpose.equals("attachment");
      String actual = attachment ? declared(file) : detect(bytes);
      if (!attachment) require(actual != null && actual.equals(file.getContentType()), "文件内容与声明的 MIME 类型不匹配");
      if (purpose.equals("qaImage")) require(actual.startsWith("image/"), "文件类型不符合当前用途");
      else if (!attachment) require(!actual.startsWith("image/"), "文件类型不符合当前用途");
      Double duration = null;
      if (!attachment && actual.startsWith("audio/")) duration = audio.duration(bytes, actual);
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
              "originalName",
              originalName(file),
              "createdAt",
              now());
      db.create("files", fid, user, n);
      storage.put(key(fid), bytes);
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
   * 核对请求用户拥有文件后构造下载响应，支持 Range 分段、ETag 缓存协商和 X-Accel 直发。
   * <p>响应语义：整文件 200；命中 {@code Range} 返回 206 与 {@code Content-Range}；{@code If-None-Match} 命中返回 304；区间越界返回 416。</p>
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param r 当前 HTTP 请求，提供认证凭证、请求头、路径参数和会话信息
   * @return 包含 HTTP 状态、响应头及约定正文的接口响应
   */
  public ResponseEntity<?> download(String id, HttpServletRequest r) { // 核对请求用户拥有文件后构造下载响应，支持 Range、ETag 与 X-Accel。
    contract.query("op007", r);
    contract.request(
        "op007", com.fasterxml.jackson.databind.node.NullNode.instance, Map.of("id", id), r);
    String user = sessions.user(r);
    ObjectNode meta = metadata(id, user, null);
    String storageKey = key(id);
    String mimeType = meta.path("mimeType").asText();
    MediaType type = MediaType.parseMediaType(mimeType);
    String name = meta.path("originalName").asText("");
    if (name.isBlank()) name = id + extension(mimeType);
    long total = downloads.size(storageKey);
    return downloads.respond(
        storageKey, name, mimeType, total, r.getHeader("Range"), r.getHeader("If-None-Match"));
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
      storage.delete(key(id));
      db.delete("files", id, user);
    } catch (IOException e) {
      throw new ApiException(500, "INTERNAL_ERROR", "文件删除失败");
    }
  }

  /**
   * 根据实际文件内容识别允许的媒体类型，避免仅信任客户端扩展名或 MIME。
   * <p>包内可见：分片上传合并完成后复用同一套魔数判断，避免两处规则漂移。</p>
   *
   * @param b 需要识别或上传的文件字节
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   */
  /**
   * 读取调用方声明的 MIME 类型，附件用途直接落库，不做字节嗅探。
   *
   * @param file 上传的文件对象
   * @return 声明类型；缺失或过长时回退为二进制流类型
   */
  private static String declared(MultipartFile file) { // 读取并规整声明的 MIME 类型。
    String type = file.getContentType();
    if (type == null || type.isBlank() || type.length() > 100) return "application/octet-stream";
    return type;
  }

  static String detect(byte[] b) { // 根据实际文件内容识别允许的媒体类型。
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
