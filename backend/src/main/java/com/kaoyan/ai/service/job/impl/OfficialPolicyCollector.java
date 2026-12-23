package com.kaoyan.ai.service.job.impl;

import static com.kaoyan.ai.common.util.Jsons.*;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.kaoyan.ai.repository.record.RecordRepository;
import com.kaoyan.ai.service.job.PolicyImportService;
import com.kaoyan.ai.service.news.NewsAudience;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** 定时同步研招网官方栏目。仅保存可追溯正文、真实发布日期及明确公布的日期。 */
@Component
public class OfficialPolicyCollector {
  private static final Logger log = LoggerFactory.getLogger(OfficialPolicyCollector.class);
  private static final String HOST = "yz.chsi.com.cn";
  private static final ZoneId CHINA = ZoneId.of("Asia/Shanghai");
  private static final Pattern ARTICLE = Pattern.compile("/kyzx/[a-zA-Z0-9]+/\\d{6}/(\\d{8})/\\d+\\.html");
  private static final Pattern YEAR = Pattern.compile("(20\\d{2})年");
  private static final String RANGE = "(20\\d{2})年(\\d{1,2})月(\\d{1,2})日\\s*(?:至|到|[-—－～~])\\s*(?:(20\\d{2})年)?(?:(\\d{1,2})月)?(\\d{1,2})日";
  private static final Map<String, String> DATE_LABELS = Map.of(
      "registration", "(?:网上)?报名时间(?:为|是|[:：])\\s*",
      "confirmation", "(?:网上确认|材料核验)时间(?:为|是|[:：])\\s*",
      "admissionTicket", "(?:准考证下载|下载打印准考证)时间(?:为|是|[:：])\\s*",
      "exam", "初试时间(?:为|是|[:：])\\s*");
  private static final List<String> CHANNELS = List.of(
      "/kyzx/jybzc/", "/kyzx/zcdh/", "/kyzx/kydt/", "/kyzx/yxzc/", "/kyzx/zsjz/", "/yzwb/");
  private static final List<String> REGIONS = List.of("北京", "天津", "河北", "山西", "内蒙古", "辽宁", "吉林", "黑龙江", "上海", "江苏", "浙江", "安徽", "福建", "江西", "山东", "河南", "湖北", "湖南", "广东", "广西", "海南", "重庆", "四川", "贵州", "云南", "西藏", "陕西", "甘肃", "青海", "宁夏", "新疆");

  private final PolicyImportService importer;
  private final RecordRepository db;
  private final boolean enabled;

  public OfficialPolicyCollector(PolicyImportService importer, RecordRepository db,
      @Value("${app.policy-online.enabled:true}") boolean enabled) {
    this.importer = importer;
    this.db = db;
    this.enabled = enabled;
  }

  @Scheduled(initialDelayString = "${app.policy-online.initial-delay-ms:15000}",
      fixedDelayString = "${app.policy-online.interval-ms:300000}")
  public void refresh() {
    if (!enabled) return;
    LocalDate today = today();
    int year = today.getYear() + (today.getMonthValue() >= 9 ? 1 : 0);
    Set<String> interestedSchools = new HashSet<>();
    Set<String> interestedRegions = new HashSet<>();
    for (String user : db.userIds()) {
      var audience = NewsAudience.resolve(db, user, year, "", "");
      interestedSchools.addAll(audience.schoolNames());
      interestedRegions.addAll(audience.regions());
    }
    Map<String, LocalDate> articles = new LinkedHashMap<>();
    for (String channel : CHANNELS) {
      try {
        Document page = fetch("https://" + HOST + channel);
        int accepted = 0;
        int targeted = 0;
        for (Element link : page.select("a[href]")) {
          String url = articleUrl(link.absUrl("href"));
          if (url == null) continue;
          Matcher path = ARTICLE.matcher(URI.create(url).getPath());
          if (!path.matches()) continue;
          LocalDate date = LocalDate.parse(path.group(1), DateTimeFormatter.BASIC_ISO_DATE);
          String title = link.text();
          boolean annual = title.contains("全国硕士研究生招生工作管理规定")
              || title.contains("全国硕士研究生招生考试公告");
          if (date.isAfter(today) || date.isBefore(today.minusMonths(annual ? 18 : 4))) continue;
          boolean relevant = interestedSchools.stream().anyMatch(title::contains)
              || interestedRegions.stream().anyMatch(title::startsWith);
          if (!annual && accepted >= 8 && (!relevant || targeted >= 20)) continue;
          if (articles.putIfAbsent(url, date) == null && !annual) {
            accepted++;
            if (relevant) targeted++;
          }
        }
      } catch (Exception ex) {
        log.warn("研招网栏目同步失败 {}: {}", channel, ex.getMessage());
      }
    }
    int synced = 0;
    for (var article : articles.entrySet()) {
      try {
        Document page = fetch(article.getKey());
        if (importArticle(page, article.getKey(), article.getValue())) synced++;
      } catch (Exception ex) {
        log.warn("研招网文章同步失败 {}: {}", article.getKey(), ex.getMessage());
      }
    }
    log.info("研招网同步完成：发现 {} 条，成功处理 {} 条", articles.size(), synced);
  }

  private Document fetch(String url) throws IOException {
    return Jsoup.connect(url).userAgent("UniversityAIUser/1.0 (policy information sync)")
        .timeout(10000).maxBodySize(2_000_000).followRedirects(false).get();
  }

  static String articleUrl(String url) {
    try {
      URI uri = URI.create(url);
      if (!"https".equals(uri.getScheme()) || !HOST.equalsIgnoreCase(uri.getHost())
          || uri.getUserInfo() != null || uri.getPort() != -1 || !ARTICLE.matcher(uri.getPath()).matches()) return null;
      return "https://" + HOST + uri.getPath();
    } catch (IllegalArgumentException ex) {
      return null;
    }
  }

  boolean importArticle(Document page, String url, LocalDate publishedDate) {
    Element titleElement = page.selectFirst(".title-box h2");
    Element body = page.selectFirst(".detail");
    if (titleElement == null || body == null || body.text().isBlank()) return false;
    String title = titleElement.text();
    if (title.isBlank() || title.length() > 200) return false;
    String text = body.text();
    String category = category(url, title);
    int year = examYear(title, publishedDate);
    String publishedAt = publishedDate.atStartOfDay(CHINA).toInstant().toString();
    String publisher = "中国研究生招生信息网";
    for (Element span : page.select(".news-msg span")) {
      if (span.text().startsWith("来源：")) {
        String originalPublisher = span.text().substring(3).strip();
        if (!originalPublisher.isBlank() && originalPublisher.length() <= 100) publisher = originalPublisher;
      }
    }
    String region = "schoolNotice".equals(category) ? null : region(title, publisher);
    ObjectNode source = obj("title", title, "url", url, "publisher", publisher,
        "publishedAt", publishedAt, "retrievedAt", now(), "version", db.fingerprint(obj("title", title, "text", text)));
    // 正文摘要以原文开头为准，完整公告可通过来源链接查阅。
    int end = text.offsetByCodePoints(0, Math.min(420, text.codePointCount(0, text.length())));
    String excerpt = text.substring(0, end) + (end < text.length() ? "…" : "");
    ObjectNode notice = obj("id", stableId(url), "title", title, "content", excerpt,
        "programId", null, "region", region, "year", year, "category", category,
        "publishedAt", publishedAt, "sources", arr(source), "version", 1);
    ArrayNode milestones = arr();
    boolean nationalAnnouncement = region == null && (title.contains("全国硕士研究生招生工作管理规定")
        || title.contains("全国硕士研究生招生考试公告"));
    boolean regionalAnnouncement = region != null && title.contains("硕士研究生")
        && (publisher.contains("考试院") || publisher.contains("招考") || publisher.contains("招生考试") || publisher.contains("教育厅"));
    if (!"schoolNotice".equals(category) && (nationalAnnouncement || regionalAnnouncement)) {
      for (var entry : DATE_LABELS.entrySet()) {
        LocalDate[] dates = extractRange(text, entry.getValue());
        if (dates == null || dates[0].getYear() != year - 1) continue;
        String mid = stableId((region == null ? "national" : region) + "-milestone:" + year + ":" + entry.getKey());
        String startsAt = dates[0].atStartOfDay(CHINA).toInstant().toString();
        String endsAt = dates[1].plusDays(1).atStartOfDay(CHINA).minusSeconds(1).toInstant().toString();
        var previous = db.find("milestones", mid, "public");
        // 同一日期被其他官方公告重复引用时保留已有来源；避免两个来源来回覆盖。
        if (previous.isPresent() && startsAt.equals(previous.get().path("startsAt").asText())
            && endsAt.equals(previous.get().path("endsAt").asText())) continue;
        if (previous.isPresent() && previous.get().path("sources").path(0).path("publishedAt").asText().compareTo(publishedAt) > 0) continue;
        milestones.add(obj("id", mid, "type", entry.getKey(), "year", year, "programId", null,
            "region", region, "startsAt", startsAt, "endsAt", endsAt, "verified", true,
            "sources", arr(source.deepCopy()), "version", 1));
      }
    }
    importer.importOfficial(notice, milestones);
    return true;
  }

  static LocalDate[] extractRange(String text, String label) {
    Matcher match = Pattern.compile(label + RANGE).matcher(text);
    if (!match.find()) return null;
    try {
      int year = Integer.parseInt(match.group(1));
      int month = Integer.parseInt(match.group(2));
      LocalDate start = LocalDate.of(year, month, Integer.parseInt(match.group(3)));
      LocalDate end = LocalDate.of(match.group(4) == null ? year : Integer.parseInt(match.group(4)),
          match.group(5) == null ? month : Integer.parseInt(match.group(5)), Integer.parseInt(match.group(6)));
      return end.isBefore(start) || end.isAfter(start.plusMonths(3)) ? null : new LocalDate[]{start, end};
    } catch (RuntimeException ex) {
      return null;
    }
  }

  static int examYear(String title, LocalDate date) {
    Matcher matcher = YEAR.matcher(title);
    if (matcher.find()) return Integer.parseInt(matcher.group(1));
    return date.getYear() + (date.getMonthValue() >= 9 ? 1 : 0);
  }

  static String region(String title, String publisher) {
    for (String region : REGIONS) {
      if (publisher.startsWith(region) && (publisher.contains("考试") || publisher.contains("招考") || publisher.contains("教育厅"))) return region;
      if (title.startsWith(region)) {
        String suffix = title.substring(region.length());
        if (suffix.matches("^(?:省|市|自治区|壮族|回族|维吾尔|[:：]|20\\d{2}).*")) return region;
      }
    }
    return null;
  }

  private static String category(String url, String title) {
    if (url.contains("/yxzc/") || url.contains("/zsjz/") || title.contains("招生简章") || title.contains("招生章程")) return "schoolNotice";
    if (title.contains("准考证")) return "admissionTicket";
    if (title.contains("网上确认") || title.contains("材料核验")) return "confirmation";
    if (title.contains("报名") || title.contains("网报")) return "registration";
    if (title.contains("初试") || title.contains("考试公告") || title.contains("考场规则")) return "exam";
    return "policy";
  }

  static String stableId(String key) {
    return UUID.nameUUIDFromBytes(("official-policy:" + key).getBytes(StandardCharsets.UTF_8)).toString();
  }
}
