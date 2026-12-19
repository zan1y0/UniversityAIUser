/**
 * 文件说明：管理端运行日志查询服务，读取 Logback 输出的滚动日志文件尾部并按级别、关键字筛选。
 */
package com.kaoyan.ai.service.auth;

import static com.kaoyan.ai.common.util.Jsons.obj;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;

/**
 * 系统运行日志查询服务。
 * <p>职责边界：只读取 LOG_PATH 下当前正在写入的 kaoyan-ai.log 与 kaoyan-ai-error.log 尾部，
 * 按行解析时间、级别、线程、traceId、logger 和正文；不修改任何日志文件。</p>
 */
@Service
public class SystemLogService {
  private static final int MAX_TAIL_BYTES = 2 * 1024 * 1024;
  private static final int MAX_MESSAGE_CHARS = 8000;
  private static final Map<String,String> LEVEL_LABELS = Map.of(
      "ERROR", "错误", "WARN", "警告", "INFO", "信息", "DEBUG", "调试", "TRACE", "追踪");
  // 与 logback-spring.xml 的 LOG_PATTERN 对齐：时间 级别 [线程] [trace=编号] 类名 - 正文
  private static final Pattern HEADER = Pattern.compile(
      "^(\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}\\.\\d{3})\\s+([A-Z]+)\\s+\\[(.*?)\\]\\s+\\[trace=([^\\]]*)\\]\\s+(\\S+)\\s+-\\s?(.*)$");
  private final Path logDir;

  /**
   * 创建运行日志服务并解析日志目录。
   *
   * @param logPath Logback 使用的日志目录，来自环境变量 LOG_PATH 或默认工作目录下的 logs
   */
  public SystemLogService(@Value("${LOG_PATH:logs}") String logPath) { // 初始化日志目录绝对路径。
    this.logDir = Paths.get(logPath).toAbsolutePath().normalize();
  }

  /**
   * 查询运行日志尾部，支持按文件来源、级别和关键字筛选，结果按时间倒序返回。
   * <p>权限前置条件：{@code hasAuthority('system:log:read')}，由 Spring 方法安全拦截器在执行前检查。</p>
   *
   * @param source 日志来源：all 为全量运行日志，error 为仅错误日志
   * @param level 日志级别筛选：ALL/ERROR/WARN/INFO/DEBUG/TRACE
   * @param keyword 关键字，匹配正文、traceId、线程或类名
   * @param limit 返回条数上限，自动限制在 1 到 200 之间
   * @return 包含日志条目、文件路径及提示信息的响应对象
   */
  @PreAuthorize("hasAuthority('system:log:read')")
  public Object view(String source, String level, String keyword, int limit) { // 读取日志尾部并筛选。
    String normalizedSource = "error".equalsIgnoreCase(source == null ? "" : source.trim()) ? "error" : "all";
    String normalizedLevel = normalizeLevel(level);
    String normalizedKeyword = keyword == null ? "" : keyword.trim();
    if (normalizedKeyword.length() > 100) normalizedKeyword = normalizedKeyword.substring(0, 100);
    int safeLimit = Math.max(1, Math.min(limit <= 0 ? 100 : limit, 200));
    String fileName = "error".equals(normalizedSource) ? "kaoyan-ai-error.log" : "kaoyan-ai.log";
    Path file = logDir.resolve(fileName).normalize();

    Map<String,Object> result = new LinkedHashMap<>();
    result.put("file", fileName);
    result.put("path", file.toString());
    result.put("source", normalizedSource);
    result.put("level", normalizedLevel);
    result.put("keyword", normalizedKeyword);
    result.put("limit", safeLimit);
    if (!Files.isRegularFile(file)) { // 日志目录可能随启动方式变化，返回明确提示而不是抛 500。
      result.put("items", List.of());
      result.put("truncated", false);
      result.put("message", "日志文件不存在：" + file);
      return result;
    }
    try {
      long fileBytes = Files.size(file);
      List<LogLine> entries = parse(readTail(file, MAX_TAIL_BYTES));
      List<Object> items = new ArrayList<>();
      for (int i = entries.size() - 1; i >= 0 && items.size() < safeLimit; i--) { // 从尾部向前扫，取最新记录。
        LogLine entry = entries.get(i);
        if (!"ALL".equals(normalizedLevel) && !normalizedLevel.equals(entry.level())) continue;
        if (!normalizedKeyword.isEmpty() && !matchesKeyword(entry, normalizedKeyword)) continue;
        String message = entry.message();
        if (message.length() > MAX_MESSAGE_CHARS) message = message.substring(0, MAX_MESSAGE_CHARS) + "\n...（内容过长，已截断）";
        items.add(obj(
            "time", entry.time(),
            "level", entry.level(),
            "levelLabel", LEVEL_LABELS.getOrDefault(entry.level(), entry.level()),
            "thread", entry.thread(),
            "traceId", entry.traceId(),
            "logger", entry.logger(),
            "message", message));
      }
      result.put("items", items);
      result.put("truncated", fileBytes > MAX_TAIL_BYTES);
      result.put("message", "");
      return result;
    }
    catch (IOException e) { // 读取失败返回可读提示，避免管理页白屏。
      result.put("items", List.of());
      result.put("truncated", false);
      result.put("message", "读取日志文件失败：" + e.getMessage());
      return result;
    }
  }

  /**
   * 规范化级别筛选值，非法值退回 ALL。
   *
   * @param level 请求传入的级别文本
   * @return 规范化后的级别
   */
  private String normalizeLevel(String level) { // 只允许已知日志级别。
    String value = level == null ? "" : level.trim().toUpperCase(Locale.ROOT);
    if (value.isEmpty() || "ALL".equals(value)) return "ALL";
    return LEVEL_LABELS.containsKey(value) ? value : "ALL";
  }

  /**
   * 判断日志条目是否包含关键字（不区分大小写）。
   *
   * @param entry 单条日志
   * @param keyword 已去空白的搜索关键字
   * @return 任意字段包含关键字时为 true
   */
  private boolean matchesKeyword(LogLine entry, String keyword) { // 正文、traceId、线程和类名都可搜索。
    String lower = keyword.toLowerCase(Locale.ROOT);
    return entry.message().toLowerCase(Locale.ROOT).contains(lower)
        || entry.traceId().toLowerCase(Locale.ROOT).contains(lower)
        || entry.logger().toLowerCase(Locale.ROOT).contains(lower)
        || entry.thread().toLowerCase(Locale.ROOT).contains(lower);
  }

  /**
   * 从文件末尾读取最多 maxBytes 字节，并丢弃可能被截断的第一行。
   *
   * @param file 日志文件路径
   * @param maxBytes 最大读取字节数
   * @return 解码后的文本
   * @throws IOException 文件读取失败时抛出
   */
  private String readTail(Path file, int maxBytes) throws IOException { // 只读尾部，避免大日志占满内存。
    try (RandomAccessFile raf = new RandomAccessFile(file.toFile(), "r")) {
      long length = raf.length();
      long start = Math.max(0L, length - maxBytes);
      raf.seek(start);
      byte[] buffer = new byte[(int) (length - start)];
      raf.readFully(buffer);
      String text = new String(buffer, StandardCharsets.UTF_8);
      if (start > 0) {
        int firstNewline = text.indexOf('\n');
        if (firstNewline >= 0) text = text.substring(firstNewline + 1);
      }
      return text;
    }
  }

  /**
   * 把日志文本解析为日志条目，日志头之后的非匹配行作为堆栈信息并入上一条日志正文。
   *
   * @param text 日志文本
   * @return 按文件顺序排列的日志条目
   */
  private List<LogLine> parse(String text) { // 支持多行异常堆栈归并到同一条日志。
    List<LogLine> entries = new ArrayList<>();
    String time = null;
    String level = null;
    String thread = null;
    String traceId = null;
    String logger = null;
    StringBuilder message = null;
    for (String line : text.split("\\r?\\n")) {
      Matcher matcher = HEADER.matcher(line);
      if (matcher.matches()) {
        if (time != null && message != null) {
          entries.add(new LogLine(time, level, thread, traceId, logger, message.toString()));
        }
        time = matcher.group(1);
        level = matcher.group(2);
        thread = matcher.group(3).trim();
        traceId = matcher.group(4).trim();
        logger = matcher.group(5);
        message = new StringBuilder(matcher.group(6));
      }
      else if (message != null) {
        message.append('\n').append(line);
      }
    }
    if (time != null && message != null) {
      entries.add(new LogLine(time, level, thread, traceId, logger, message.toString()));
    }
    return entries;
  }

  /**
   * 解析后的单条运行日志。
   */
  private record LogLine(String time, String level, String thread, String traceId, String logger, String message) {}
}