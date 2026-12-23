/**
 * 文件说明：分片上传会话服务，负责创建会话、接收分片、查询断点、合并校验与清理，支撑 300MiB 以内的超大文件上传。
 */
package com.kaoyan.ai.infrastructure.storage;

import static com.kaoyan.ai.common.util.Jsons.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.kaoyan.ai.common.exception.ApiException;
import com.kaoyan.ai.repository.record.RecordRepository;
import com.kaoyan.ai.service.auth.SessionService;
import jakarta.servlet.http.HttpServletRequest;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.SequenceInputStream;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.*;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 分片上传会话服务，负责创建会话、接收分片、查询断点、合并校验与清理。
 * <p>主要协作依赖：{@code RecordRepository db}；{@code SessionService sessions}；{@code StorageBackend storage}。</p>
 * <p>存储布局：会话状态存 {@code upload_sessions} 聚合表；分片字节存存储后端的 {@code uploads/<uploadId>/<index>}，
 * 合并时按序串成一条输入流写最终键，内存占用与文件大小无关。</p>
 * <p>并发语义：分片写入只碰存储、不写数据库，因此同一用户的多个分片可以并行；只有创建、合并、取消三步写会话行。</p>
 * <p>完整性语义：每片长度必须等于约定值；合并后再核对总字节数，并在客户端给出 sha256 时校验整文件摘要。</p>
 */
@Service
public class UploadSessionService {
  /** 单次上传允许的最大总字节数，300MiB。 */
  private static final long MAX_TOTAL_BYTES = 314572800L;
  /** 分片下限，1MiB；再小会让请求数过多。 */
  private static final int MIN_CHUNK_BYTES = 1048576;
  /** 分片上限，8MiB；受 {@code spring.servlet.multipart} 与网关限制约束。 */
  private static final int MAX_CHUNK_BYTES = 8388608;
  /** 客户端未指定分片大小时的默认值，5MiB：300MiB 拆成 60 片。 */
  private static final int DEFAULT_CHUNK_BYTES = 5242880;
  /** 会话有效期，超时未合并的会话在下次创建时被清理。 */
  private static final long EXPIRE_MILLIS = 24L * 3600L * 1000L;
  /** 上传会话表名，须与 AggregateTable 白名单保持一致。 */
  private static final String TABLE = "upload_sessions";
  /** 文件名最大长度，与 files 表的 originalName 约束一致。 */
  private static final int MAX_NAME_LENGTH = 100;
  /** 允许的用途；attachment 供教学资料等通用附件使用，不做魔数限制。 */
  private static final Set<String> PURPOSES =
      Set.of("qaImage", "avatarAudio", "interviewAudio", "attachment");
  /** 不校验魔数的用途。 */
  private static final Set<String> OPEN_PURPOSES = Set.of("attachment");
  private static final Pattern SHA256 = Pattern.compile("[0-9a-f]{64}");
  private static final Pattern MIME = Pattern.compile("[a-z0-9.+-]+/[a-z0-9.+-]+");
  private static final String UPLOADS_PREFIX = "uploads/";
  private final RecordRepository db;
  private final SessionService sessions;
  private final StorageBackend storage;

  /**
   * 创建分片上传服务。
   *
   * @param db 业务持久化访问组件
   * @param sessions 请求身份和会话辅助服务
   * @param storage 二进制存储后端
   */
  public UploadSessionService(
      RecordRepository db, SessionService sessions, StorageBackend storage) { // 保存依赖。
    this.db = db;
    this.sessions = sessions;
    this.storage = storage;
  }

  /**
   * 创建上传会话：校验入参、计算分片数、清理过期会话；客户端给出 sha256 且已有同内容文件时直接返回已完成会话。
   *
   * @param body 创建会话的请求正文
   * @param r 当前 HTTP 请求
   * @return 约定格式的上传会话视图
   */
  @Transactional
  public ObjectNode create(JsonNode body, HttpServletRequest r) { // 创建上传会话。
    String user = sessions.user(r);
    require(body != null && body.isObject(), "缺少上传会话参数");
    String fileName = cleanName(body.path("fileName").asText(""));
    require(!fileName.isEmpty(), "文件名不能为空");
    String mimeType = body.path("mimeType").asText("").trim().toLowerCase(Locale.ROOT);
    require(MIME.matcher(mimeType).matches(), "文件类型格式不正确");
    long sizeBytes = body.path("sizeBytes").asLong(0);
    require(sizeBytes > 0 && sizeBytes <= MAX_TOTAL_BYTES, "文件大小须在 1 字节到 300MiB 之间");
    String purpose = body.path("purpose").asText("");
    require(PURPOSES.contains(purpose), "文件用途不合法");
    String sha256 = null;
    JsonNode digest = body.path("sha256");
    if (digest.isTextual() && !digest.asText().isBlank()) {
      sha256 = digest.asText().trim().toLowerCase(Locale.ROOT);
      require(SHA256.matcher(sha256).matches(), "摘要须为 64 位小写十六进制");
    }
    int chunkSize = chunkSize(body.path("chunkSize").asInt(0), sizeBytes);
    int totalParts = (int) ((sizeBytes + chunkSize - 1) / chunkSize);
    purgeExpired(user);
    String id = id();
    String createdAt = now();
    ObjectNode session = obj(
        "id", id,
        "purpose", purpose,
        "fileName", fileName,
        "mimeType", mimeType,
        "sizeBytes", sizeBytes,
        "chunkSize", chunkSize,
        "totalParts", totalParts,
        "status", "open",
        "fileId", null,
        "sha256", sha256,
        "createdAt", createdAt,
        "updatedAt", createdAt,
        "expiresAt", Instant.now().plusMillis(EXPIRE_MILLIS).toString());
    // 秒传：同一用户已有同摘要、同大小、同用途的文件时，直接给出已完成会话，前端不必再传分片。
    ObjectNode existing = sha256 == null ? null : existingFile(user, sha256, sizeBytes, purpose);
    if (existing != null) {
      session.put("status", "completed");
      session.put("fileId", existing.path("id").asText());
    }
    db.create(TABLE, id, user, session);
    return sessionView(session);
  }

  /**
   * 读取会话当前进度，返回已收取与缺失的分片序号，供前端续传。
   *
   * @param uploadId 上传会话标识
   * @param r 当前 HTTP 请求
   * @return 约定格式的上传会话视图
   */
  public ObjectNode status(String uploadId, HttpServletRequest r) { // 查询上传会话进度。
    return sessionView(load(uploadId, sessions.user(r)));
  }

  /**
   * 接收一个分片：校验会话与序号、按约定长度限流写入，返回最新的已收与缺失分片。
   *
   * @param uploadId 上传会话标识
   * @param index 分片序号，从 0 开始
   * @param r 当前 HTTP 请求，正文字节由调用方直接写入存储
   * @return 分片确认视图
   * @throws IOException 当写入存储失败时抛出
   */
  public ObjectNode part(String uploadId, int index, HttpServletRequest r) throws IOException { // 接收一个分片。
    String user = sessions.user(r);
    ObjectNode session = load(uploadId, user);
    require("open".equals(text(session, "status")), "上传会话已结束，请重新创建");
    int totalParts = session.path("totalParts").asInt();
    require(index >= 0 && index < totalParts, "分片序号超出范围");
    long expected = partSize(session, index);
    long declared = r.getContentLengthLong();
    if (declared >= 0) require(declared == expected, "分片大小与约定不一致");
    String expectedDigest = headerDigest(r.getHeader("X-Chunk-SHA256"));
    String partKey = partKey(uploadId, index);
    MessageDigest digest = expectedDigest == null ? null : sha256();
    try (InputStream raw = new LimitedInputStream(r.getInputStream(), expected);
        InputStream input = digest == null ? raw : new DigestInputStream(raw, digest)) {
      storage.put(partKey, input);
    } catch (ApiException e) {
      quietDelete(partKey);
      throw e;
    } catch (IOException e) {
      quietDelete(partKey);
      throw new ApiException(500, "INTERNAL_ERROR", "分片保存失败");
    }
    long written = storage.size(partKey);
    if (written != expected) {
      quietDelete(partKey);
      throw new ApiException(422, "VALIDATION_FAILED", "分片大小与约定不一致");
    }
    if (digest != null && !expectedDigest.equals(hex(digest.digest()))) {
      quietDelete(partKey);
      throw new ApiException(422, "CHUNK_CHECKSUM_MISMATCH", "分片校验失败，请重新上传该分片");
    }
    return obj(
        "uploadId", uploadId,
        "index", index,
        "sizeBytes", written,
        "receivedParts", parts(receivedParts(session)),
        "missingParts", parts(missingParts(session)));
  }

  /**
   * 合并所有分片为最终文件：核对完整性、按需校验 sha256、校验媒体魔数、登记 files 记录并清理分片。
   *
   * @param uploadId 上传会话标识
   * @param r 当前 HTTP 请求
   * @return 合并后的文件视图
   */
  @Transactional
  public ObjectNode complete(String uploadId, HttpServletRequest r) { // 合并分片并登记文件。
    String user = sessions.user(r);
    ObjectNode session = load(uploadId, user);
    String state = text(session, "status");
    if ("completed".equals(state)) {
      String fileId = session.path("fileId").asText("");
      require(!fileId.isEmpty(), "上传会话已完成但缺少文件标识");
      return chunkedFile(db.get("files", fileId, user));
    }
    require("open".equals(state), "上传会话已结束，请重新创建");
    List<Integer> missing = missingParts(session);
    if (!missing.isEmpty())
      throw ApiException.state("还有 " + missing.size() + " 个分片未上传，请续传后再合并");
    String purpose = text(session, "purpose");
    long sizeBytes = session.path("sizeBytes").asLong();
    String sha256 = session.path("sha256").isTextual() ? session.path("sha256").asText() : null;
    String fid = id();
    int totalParts = session.path("totalParts").asInt();
    String digest = merge(uploadId, fid, sizeBytes, sha256, totalParts);
    String mimeType = text(session, "mimeType");
    if (!OPEN_PURPOSES.contains(purpose)) {
      String actual = detectHead(fid);
      if (actual == null || !actual.equals(mimeType)) {
        quietDelete(fid);
        throw new ApiException(422, "VALIDATION_FAILED", "文件内容与声明的 MIME 类型不匹配");
      }
      boolean image = actual.startsWith("image/");
      if (purpose.equals("qaImage") != image) {
        quietDelete(fid);
        throw new ApiException(422, "VALIDATION_FAILED", "文件类型不符合当前用途");
      }
    }
    ObjectNode meta = obj(
        "id", fid,
        "purpose", purpose,
        "mimeType", mimeType,
        "sizeBytes", sizeBytes,
        "durationSeconds", null,
        "originalName", text(session, "fileName"),
        "sha256", digest,
        "createdAt", now());
    try {
      db.create("files", fid, user, meta);
    } catch (RuntimeException e) {
      quietDelete(fid);
      throw e;
    }
    for (int i = 0; i < totalParts; i++) quietDelete(partKey(uploadId, i));
    session.put("status", "completed");
    session.put("fileId", fid);
    session.put("updatedAt", now());
    db.replace(TABLE, uploadId, user, session);
    return chunkedFile(meta);
  }

  /**
   * 取消上传会话：删除已写入的分片与会话记录，允许重新创建同名上传。
   *
   * @param uploadId 上传会话标识
   * @param r 当前 HTTP 请求
   */
  public void cancel(String uploadId, HttpServletRequest r) { // 取消上传会话并清理分片。
    String user = sessions.user(r);
    ObjectNode session = load(uploadId, user);
    int totalParts = session.path("totalParts").asInt();
    for (int i = 0; i < totalParts; i++) quietDelete(partKey(uploadId, i));
    db.delete(TABLE, uploadId, user);
  }

  /**
   * 把分片按序串成一条流写入最终键，边写边算摘要，写完核对总长度与摘要。
   *
   * @param uploadId 上传会话标识
   * @param fid 目标文件标识，同时作为存储键
   * @param sizeBytes 约定的总字节数
   * @param sha256 客户端给出的整文件摘要，可为 null
   * @param totalParts 分片总数
   * @return 实际写入后得到的摘要；未要求校验时返回客户端给出值或 null
   */
  private String merge(
      String uploadId, String fid, long sizeBytes, String sha256, int totalParts) { // 合并分片并校验完整性。
    List<InputStream> open = new ArrayList<>();
    MessageDigest md = null;
    if (sha256 != null) {
      try {
        md = MessageDigest.getInstance("SHA-256");
      } catch (NoSuchAlgorithmException e) {
        throw new ApiException(500, "INTERNAL_ERROR", "无法初始化摘要算法");
      }
    }
    try {
      for (int i = 0; i < totalParts; i++) open.add(storage.open(partKey(uploadId, i)));
      InputStream merged = new SequenceInputStream(Collections.enumeration(open));
      InputStream source = md == null ? merged : new DigestInputStream(merged, md);
      storage.put(fid, source);
      long written = storage.size(fid);
      if (written != sizeBytes) {
        quietDelete(fid);
        throw new ApiException(422, "VALIDATION_FAILED", "合并后的文件大小与约定不一致");
      }
      String actual = md == null ? sha256 : hex(md.digest());
      if (sha256 != null && !sha256.equals(actual)) {
        quietDelete(fid);
        throw new ApiException(422, "VALIDATION_FAILED", "文件校验未通过，请重新上传");
      }
      return actual;
    } catch (IOException e) {
      quietDelete(fid);
      throw new ApiException(500, "INTERNAL_ERROR", "文件合并失败");
    } finally {
      for (InputStream input : open) {
        try {
          input.close();
        } catch (IOException ignored) {
          // 关闭异常不覆盖主流程结果，残留句柄由 JVM 结束时回收。
        }
      }
    }
  }

  /**
   * 读取合并文件的前 16 字节做魔数判断，避免把伪装成图片或音频的文件登记为可用素材。
   *
   * @param fid 文件标识
   * @return 识别出的 MIME 类型；无法识别时返回 null
   */
  private String detectHead(String fid) { // 读取文件头做魔数判断。
    byte[] head = new byte[16];
    try (InputStream input = storage.open(fid)) {
      int read = input.readNBytes(head, 0, head.length);
      if (read < 12) return null;
    } catch (IOException e) {
      return null;
    }
    return FileService.detect(head);
  }

  /**
   * 载入会话并确认归属；会话不存在或不属于当前用户时按资源不存在处理。
   *
   * @param uploadId 上传会话标识
   * @param user 当前用户
   * @return 会话负载
   */
  private ObjectNode load(String uploadId, String user) { // 载入会话并确认归属。
    return db.get(TABLE, key(uploadId), user);
  }

  /**
   * 校验上传会话标识格式，避免把任意字符串当成资源键。
   *
   * @param uploadId 上传会话标识
   * @return 规范化后的标识
   */
  private String key(String uploadId) { // 校验标识格式。
    try {
      UUID.fromString(uploadId);
    } catch (Exception e) {
      throw ApiException.missing();
    }
    return uploadId;
  }

  /**
   * 组装分片在存储后端中的键。
   *
   * @param uploadId 上传会话标识
   * @param index 分片序号
   * @return 存储键，例如 {@code uploads/<uuid>/3}
   */
  private String partKey(String uploadId, int index) { // 组装分片存储键。
    return UPLOADS_PREFIX + uploadId + "/" + index;
  }

  /**
   * 计算指定分片应有的字节数：最后一片按剩余长度收窄。
   *
   * @param session 会话负载
   * @param index 分片序号
   * @return 该分片的字节数
   */
  private long partSize(ObjectNode session, int index) { // 计算分片应有字节数。
    long chunk = session.path("chunkSize").asLong(DEFAULT_CHUNK_BYTES);
    long size = session.path("sizeBytes").asLong();
    return Math.min(chunk, size - chunk * index);
  }

  /**
   * 扫描已落盘的分片序号。
   *
   * @param session 会话负载
   * @return 已收到的分片序号，升序
   */
  private List<Integer> receivedParts(ObjectNode session) { // 扫描已落盘分片。
    int totalParts = session.path("totalParts").asInt();
    String uploadId = text(session, "id");
    List<Integer> received = new ArrayList<>();
    for (int i = 0; i < totalParts; i++)
      if (storage.exists(partKey(uploadId, i))) received.add(i);
    return received;
  }

  /**
   * 计算尚未收到的分片序号。
   *
   * @param session 会话负载
   * @return 缺失的分片序号，升序
   */
  private List<Integer> missingParts(ObjectNode session) { // 计算缺失分片。
    int totalParts = session.path("totalParts").asInt();
    String uploadId = text(session, "id");
    List<Integer> missing = new ArrayList<>();
    for (int i = 0; i < totalParts; i++)
      if (!storage.exists(partKey(uploadId, i))) missing.add(i);
    return missing;
  }

  /**
   * 把会话负载转成对外视图，补齐已收与缺失分片。
   *
   * @param session 会话负载
   * @return 上传会话视图
   */
  private ObjectNode sessionView(ObjectNode session) { // 组装会话视图。
    ObjectNode view = obj(
        "id", text(session, "id"),
        "status", text(session, "status"),
        "fileName", text(session, "fileName"),
        "mimeType", text(session, "mimeType"),
        "purpose", text(session, "purpose"),
        "sizeBytes", session.path("sizeBytes").asLong(),
        "chunkSize", session.path("chunkSize").asInt(),
        "totalParts", session.path("totalParts").asInt(),
        "receivedParts", parts("completed".equals(text(session, "status"))
            ? Collections.emptyList()
            : receivedParts(session)),
        "fileId", session.path("fileId").isTextual() ? session.path("fileId").asText() : null,
        "expiresAt", text(session, "expiresAt"));
    return view;
  }

  /**
   * 把文件负载转成合并结果视图。
   *
   * @param meta files 表中的文件负载
   * @return 分片上传结果视图
   */
  private ObjectNode chunkedFile(ObjectNode meta) { // 组装合并结果视图。
    return obj(
        "id", meta.path("id").asText(),
        "purpose", meta.path("purpose").asText(),
        "mimeType", meta.path("mimeType").asText(),
        "sizeBytes", meta.path("sizeBytes").asLong(),
        "originalName", meta.path("originalName").isTextual() ? meta.path("originalName").asText() : null,
        "sha256", meta.path("sha256").isTextual() ? meta.path("sha256").asText() : null,
        "createdAt", meta.path("createdAt").asText());
  }

  /**
   * 把序号列表转成 JSON 数组。
   *
   * @param values 序号列表
   * @return JSON 数组
   */
  private ArrayNode parts(List<Integer> values) { // 序号列表转 JSON 数组。
    ArrayNode array = arr();
    for (Integer value : values) array.add(value);
    return array;
  }

  /**
   * 在本人已有文件中查找同摘要、同大小、同用途的文件，命中即为秒传。
   *
   * @param user 当前用户
   * @param sha256 整文件摘要
   * @param sizeBytes 文件字节数
   * @param purpose 文件用途
   * @return 命中的文件负载；未命中返回 null
   */
  private ObjectNode existingFile(String user, String sha256, long sizeBytes, String purpose) { // 查找同内容文件。
    for (ObjectNode file : db.list("files", user)) {
      if (!sha256.equals(file.path("sha256").asText())) continue;
      if (file.path("sizeBytes").asLong() != sizeBytes) continue;
      if (!purpose.equals(file.path("purpose").asText())) continue;
      String id = file.path("id").asText();
      if (!id.isEmpty() && storage.exists(id)) return file;
    }
    return null;
  }

  /**
   * 清理本人已过期且未合并的会话及分片，避免长期占用磁盘。
   *
   * @param user 当前用户
   */
  private void purgeExpired(String user) { // 清理过期会话。
    Instant deadline = Instant.now();
    for (ObjectNode session : db.list(TABLE, user)) {
      if (!"open".equals(text(session, "status"))) continue;
      String expiresAt = text(session, "expiresAt");
      Instant expire;
      try {
        expire = Instant.parse(expiresAt);
      } catch (RuntimeException e) {
        continue;
      }
      if (expire.isAfter(deadline)) continue;
      String uploadId = text(session, "id");
      int totalParts = session.path("totalParts").asInt();
      for (int i = 0; i < totalParts; i++) quietDelete(partKey(uploadId, i));
      try {
        db.delete(TABLE, uploadId, user);
      } catch (RuntimeException ignored) {
        // 过期会话删除失败不影响新建，下一次创建会再次尝试。
      }
    }
  }

  /**
   * 按总长度把客户端给出的分片大小夹到允许区间；过小会让请求数暴涨，过大则与网关限制冲突。
   *
   * @param requested 客户端期望的分片大小，0 表示未指定
   * @param sizeBytes 文件总字节数
   * @return 实际使用的分片大小
   */
  private int chunkSize(int requested, long sizeBytes) { // 计算分片大小。
    int chunk = requested <= 0 ? DEFAULT_CHUNK_BYTES : requested;
    chunk = Math.max(MIN_CHUNK_BYTES, Math.min(MAX_CHUNK_BYTES, chunk));
    return (int) Math.min(chunk, sizeBytes);
  }

  /**
   * 清洗客户端文件名：去掉路径部分与控制字符，并限制长度。
   *
   * @param raw 客户端给出的文件名
   * @return 清洗后的文件名，可能为空串
   */
  private String cleanName(String raw) { // 清洗文件名。
    String value = raw == null ? "" : raw;
    int slash = Math.max(value.lastIndexOf('/'), value.lastIndexOf('\\'));
    if (slash >= 0) value = value.substring(slash + 1);
    StringBuilder builder = new StringBuilder();
    for (int i = 0; i < value.length() && builder.length() < MAX_NAME_LENGTH; i++) {
      char ch = value.charAt(i);
      if (ch < 0x20 || ch == 0x7f) continue;
      builder.append(ch);
    }
    return builder.toString().trim();
  }

  /**
   * 读取 JSON 文本字段，缺失时返回空串。
   *
   * @param node 目标节点
   * @param field 字段名
   * @return 字段文本或空串
   */
  private String text(JsonNode node, String field) { // 读取文本字段。
    JsonNode value = node.path(field);
    return value.isTextual() ? value.asText() : "";
  }

  /**
   * 解析并校验分片摘要请求头：未提供时返回 null 以兼容旧客户端，提供时必须是 64 位十六进制。
   *
   * @param raw 请求头原文
   * @return 规范化的小写摘要或 null
   */
  private String headerDigest(String raw) { // 校验分片摘要请求头。
    if (raw == null || raw.isBlank()) return null;
    String digest = raw.trim().toLowerCase(Locale.ROOT);
    require(SHA256.matcher(digest).matches(), "分片摘要须为 64 位小写十六进制");
    return digest;
  }

  /**
   * 初始化 SHA-256 摘要器。
   *
   * @return 新的 SHA-256 MessageDigest
   */
  private MessageDigest sha256() { // 初始化 SHA-256 摘要器。
    try {
      return MessageDigest.getInstance("SHA-256");
    } catch (NoSuchAlgorithmException e) {
      throw new ApiException(500, "INTERNAL_ERROR", "无法初始化摘要算法");
    }
  }

  /**
   * 把摘要字节转成小写十六进制。
   *
   * @param bytes 摘要字节
   * @return 十六进制字符串
   */
  private String hex(byte[] bytes) { // 摘要转十六进制。
    StringBuilder builder = new StringBuilder(bytes.length * 2);
    for (byte b : bytes) builder.append(Character.forDigit((b >> 4) & 0xf, 16)).append(Character.forDigit(b & 0xf, 16));
    return builder.toString();
  }

  /**
   * 尽力删除存储键，失败不影响主流程。
   *
   * @param key 存储键
   */
  private void quietDelete(String key) { // 尽力删除存储键。
    try {
      storage.delete(key);
    } catch (IOException | RuntimeException ignored) {
      // 清理失败留给后续过期清理任务处理。
    }
  }

  /**
   * 限长输入流：读满约定字节后再读到任何内容都视为客户端多发，直接拒绝，避免落盘超量。
   */
  private static final class LimitedInputStream extends FilterInputStream {
    private final long limit;
    private long count;

    LimitedInputStream(InputStream input, long limit) { // 记录上限。
      super(input);
      this.limit = limit;
    }

    @Override
    public int read() throws IOException {
      int value = super.read();
      if (value >= 0) advance(1);
      return value;
    }

    @Override
    public int read(byte[] buffer, int offset, int length) throws IOException {
      int read = super.read(buffer, offset, length);
      if (read > 0) advance(read);
      return read;
    }

    private void advance(int bytes) { // 累加并在超限时拒绝。
      count += bytes;
      if (count > limit) throw new ApiException(422, "VALIDATION_FAILED", "分片大小与约定不一致");
    }
  }
}