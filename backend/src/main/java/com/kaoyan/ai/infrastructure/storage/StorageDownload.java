/**
 * 文件说明：把「存储键 + 元信息」转成带 Range/ETag 的下载响应。
 * 文件下载（op007）与教学附件下载（op112/113/907）共用这一份实现，避免两套区间语义漂移。
 */
package com.kaoyan.ai.infrastructure.storage;

import com.kaoyan.ai.common.exception.ApiException;
import java.io.*;
import java.net.URLEncoder;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.AbstractResource;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.*;
import org.springframework.stereotype.Service;

/**
 * 下载响应构造器：整文件 200、命中 Range 206、ETag 命中 304、区间越界 416；开启 X-Accel 时只回响应头。
 */
@Service
public class StorageDownload {
  private static final String ACCEL_PREFIX = "/_protected/";
  private final StorageBackend storage;
  private final boolean xAccel;

  /**
   * 创建下载响应构造器。
   *
   * @param storage 二进制存储后端
   * @param xAccel 是否开启 X-Accel 内部跳转，仅在后端位于 Nginx 之后时可用
   */
  public StorageDownload(
      StorageBackend storage, @Value("${app.files.x-accel-enabled:false}") boolean xAccel) {
    this.storage = storage;
    this.xAccel = xAccel;
  }

  /**
   * 组装符合 RFC 6266 的下载响应头，同时给出 ASCII 回退名与 UTF-8 编码名。
   *
   * @param name 下载时展示的文件名
   * @return Content-Disposition 头取值
   */
  public String disposition(String name) { // 组装符合 RFC 6266 的下载响应头。
    String ascii = name.replaceAll("[^\\x20-\\x7E]", "_").replace("\"", "_").replace("\\", "_");
    if (ascii.isBlank()) ascii = "download";
    String encoded = URLEncoder.encode(name, StandardCharsets.UTF_8).replace("+", "%20");
    return "attachment; filename=\"" + ascii + "\"; filename*=UTF-8''" + encoded;
  }

  /**
   * 读取存储对象的字节数；对象不存在时按 404 处理。
   *
   * @param storageKey 存储键
   * @return 字节数
   */
  public long size(String storageKey) { // 读取存储对象的字节数。
    try {
      return storage.size(storageKey);
    } catch (IOException e) {
      throw ApiException.missing();
    }
  }

  /**
   * 按存储键构造下载响应，支持 Range 分段、ETag 协商与 X-Accel 直发。
   *
   * @param storageKey 存储键
   * @param name 下载时展示的文件名
   * @param mimeType 内容类型
   * @param total 文件总字节数
   * @param rangeHeader 请求的 Range 头，可能为空
   * @param ifNoneMatch 请求的 If-None-Match 头，可能为空
   * @return 包含 200/206/304/416 语义的响应
   */
  public ResponseEntity<?> respond(
      String storageKey, String name, String mimeType, long total, String rangeHeader, String ifNoneMatch) { // 构造下载响应。
    MediaType type;
    try {
      type = MediaType.parseMediaType(mimeType);
    } catch (RuntimeException e) {
      type = MediaType.APPLICATION_OCTET_STREAM;
    }
    if (xAccel) {
      Path local = storage.localPath(storageKey);
      if (local != null)
        return ResponseEntity.ok()
            .contentType(type)
            .header("X-Accel-Redirect", ACCEL_PREFIX + storageKey)
            .header("Content-Disposition", disposition(name))
            .header("Cache-Control", "private, no-store")
            .header("X-Content-Type-Options", "nosniff")
            .build();
    }
    String etag = storageKey + "-" + total;
    if (matchesEtag(ifNoneMatch, etag))
      return ResponseEntity.status(HttpStatus.NOT_MODIFIED)
          .eTag(etag)
          .header("Accept-Ranges", "bytes")
          .header("Cache-Control", "private, no-store")
          .build();
    RangeRequest range = RangeRequest.parse(rangeHeader, total);
    if (range.unsatisfiable())
      return ResponseEntity.status(HttpStatus.REQUESTED_RANGE_NOT_SATISFIABLE)
          .header("Accept-Ranges", "bytes")
          .header("Content-Range", "bytes */" + total)
          .build();
    long start = range.partial() ? range.start() : 0;
    long length = range.partial() ? range.end() - range.start() + 1 : total;
    ResponseEntity.BodyBuilder builder =
        (range.partial() ? ResponseEntity.status(HttpStatus.PARTIAL_CONTENT) : ResponseEntity.ok())
            .contentType(type)
            .header("Accept-Ranges", "bytes")
            .header("Content-Disposition", disposition(name))
            .header("Cache-Control", "private, no-store")
            .header("X-Content-Type-Options", "nosniff")
            .eTag(etag)
            .contentLength(length);
    if (range.partial()) builder.header("Content-Range", range.header(total));
    return builder.body(payload(storageKey, start, length));
  }

  /**
   * 判断请求携带的 If-None-Match 是否与当前 ETag 一致，支持弱校验前缀与多值列表。
   *
   * @param header 请求头取值，可能为空
   * @param etag 当前文件 ETag，不含引号
   * @return 命中返回 true
   */
  private boolean matchesEtag(String header, String etag) { // 判断 If-None-Match 是否命中当前 ETag。
    if (header == null) return false;
    if (header.trim().equals("*")) return true;
    for (String candidate : header.split(",")) {
      String value = candidate.trim();
      if (value.startsWith("W/")) value = value.substring(2);
      if (value.equals("\"" + etag + "\"")) return true;
    }
    return false;
  }

  /**
   * 构造响应体：本地存储用通道切片，其他存储用跳读加长度限制的输入流，全程不整体读入内存。
   *
   * @param storageKey 存储键
   * @param start 起始字节偏移
   * @param length 本次发送的字节数
   * @return 可直接由 Spring 流式写出的资源
   */
  private org.springframework.core.io.Resource payload(String storageKey, long start, long length) { // 构造响应体。
    Path local = storage.localPath(storageKey);
    if (local != null) return new SliceResource(local, start, length);
    try {
      InputStream input = storage.open(storageKey);
      if (start > 0 && input.skip(start) != start) {
        input.close();
        throw ApiException.missing();
      }
      return new InputStreamResource(new BoundedInputStream(input, length));
    } catch (IOException e) {
      throw ApiException.missing();
    }
  }

  /**
   * 单段 Range 请求解析结果，同时表达"未请求区间""合法区间""无法满足"三种情形。
   * <p>包内可见：教学附件与文件下载共用同一条区间解析规则。</p>
   *
   * @param start 起始偏移，整文件时为 0
   * @param end 结束偏移，含端点
   * @param partial 是否为 206 分段响应
   * @param unsatisfiable 区间是否越界，需要返回 416
   */
  record RangeRequest(long start, long end, boolean partial, boolean unsatisfiable) {

    /**
     * 解析 Range 头；语法不认识或是多段区间时按整文件返回，避免实现半套多段拼接。
     *
     * @param header Range 请求头取值，可能为空
     * @param total 文件总字节数
     * @return 解析结果，永不为 null
     */
    static RangeRequest parse(String header, long total) { // 解析单段 Range 头。
      RangeRequest whole = new RangeRequest(0, total - 1, false, false);
      if (header == null || !header.startsWith("bytes=")) return whole;
      String spec = header.substring(6).trim();
      if (spec.isEmpty() || spec.contains(",")) return whole;
      int dash = spec.indexOf('-');
      if (dash < 0) return whole;
      String from = spec.substring(0, dash).trim();
      String to = spec.substring(dash + 1).trim();
      try {
        long start;
        long end;
        if (from.isEmpty()) {
          if (to.isEmpty()) return whole;
          long suffix = Long.parseLong(to);
          if (suffix <= 0) return new RangeRequest(0, 0, false, true);
          start = Math.max(0, total - suffix);
          end = total - 1;
        } else {
          start = Long.parseLong(from);
          end = to.isEmpty() ? total - 1 : Math.min(Long.parseLong(to), total - 1);
        }
        if (start < 0 || start >= total || end < start) return new RangeRequest(0, 0, false, true);
        return new RangeRequest(start, end, true, false);
      } catch (NumberFormatException e) {
        return whole;
      }
    }

    /**
     * 组装 Content-Range 响应头。
     *
     * @param total 文件总字节数
     * @return 形如 {@code bytes 0-99/1000} 的头取值
     */
    String header(long total) { // 组装 Content-Range 响应头。
      return "bytes " + start + "-" + end + "/" + total;
    }
  }

  /**
   * 限定读取长度的输入流包装，保证响应体在指定字节处结束。
   */
  private static final class BoundedInputStream extends FilterInputStream {
    private long remaining;

    BoundedInputStream(InputStream input, long limit) { // 包裹底层流并限制可读字节数。
      super(input);
      this.remaining = limit;
    }

    @Override
    public int read() throws IOException {
      if (remaining <= 0) return -1;
      int value = super.read();
      if (value >= 0) remaining--;
      return value;
    }

    @Override
    public int read(byte[] buffer, int offset, int length) throws IOException {
      if (remaining <= 0) return -1;
      int read = super.read(buffer, offset, (int) Math.min(length, remaining));
      if (read > 0) remaining -= read;
      return read;
    }

    @Override
    public long skip(long count) throws IOException {
      long skipped = super.skip(Math.min(count, Math.max(0, remaining)));
      remaining -= Math.max(0, skipped);
      return skipped;
    }

    @Override
    public int available() throws IOException {
      return (int) Math.min(super.available(), Math.max(0, remaining));
    }
  }

  /**
   * 本地文件的区间资源，按偏移打开通道并限制长度，避免把整个文件读入内存。
   */
  private static final class SliceResource extends AbstractResource {
    private final Path path;
    private final long start;
    private final long length;

    SliceResource(Path path, long start, long length) { // 记录切片位置与长度。
      this.path = path;
      this.start = start;
      this.length = length;
    }

    @Override
    public String getDescription() {
      return path + "[" + start + "," + length + "]";
    }

    @Override
    public InputStream getInputStream() throws IOException {
      FileChannel channel = FileChannel.open(path, StandardOpenOption.READ);
      channel.position(start);
      return new BoundedInputStream(Channels.newInputStream(channel), length);
    }

    @Override
    public boolean exists() {
      return Files.isRegularFile(path);
    }

    @Override
    public long contentLength() {
      return length;
    }
  }
}