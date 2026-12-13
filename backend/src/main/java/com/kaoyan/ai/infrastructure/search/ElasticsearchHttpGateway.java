/**
 * 文件说明：Elasticsearch HTTPS REST 网关实现，使用 JDK HttpClient、CA 证书和 Basic Auth，兼容 Java 17。
 */
package com.kaoyan.ai.infrastructure.search;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.kaoyan.ai.common.Jsons;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.util.Base64;
import java.util.Iterator;
import java.util.List;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 直连 Elasticsearch REST。只暴露业务需要的搜索、索引与批量方法，所有请求携带配置的认证与 TLS 信任链。
 */
@Component
@ConditionalOnProperty(name = "app.elasticsearch.enabled", havingValue = "true")
public class ElasticsearchHttpGateway implements ProgramSearchGateway {
  private static final Logger log = LoggerFactory.getLogger(ElasticsearchHttpGateway.class);
  private static final String JSON = "application/json";

  private final ElasticsearchProperties props;
  private final HttpClient http;
  private final String base;
  private final String authorization;

  public ElasticsearchHttpGateway(ElasticsearchProperties props) { // 初始化ElasticsearchHttpGateway，保存依赖或初始数据。
    this.props = props;
    this.base = props.getUrl().replaceAll("/+$", "");
    this.authorization = basicAuth(props.getUsername(), props.getPassword());
    HttpClient.Builder builder =
        HttpClient.newBuilder().connectTimeout(Duration.ofMillis(props.getConnectTimeoutMs()));
    SSLContext ssl = sslContext();
    if (ssl != null) builder.sslContext(ssl);
    this.http = builder.build();
  }

  @Override
  public boolean ready() { // 检查搜索索引或别名是否可供查询。
    if (!clusterReady()) return false;
    try {
      return request(
              "GET",
              "/_alias/" + safeName(props.getIndexAlias()),
              null,
              props.getRequestTimeoutMs(),
              true)
          != null;
    } catch (RuntimeException e) {
      log.debug("Elasticsearch 读别名不可用：{}", e.getMessage());
      return false;
    }
  }

  @Override
  public boolean clusterReady() { // 检查 Elasticsearch 集群是否可访问。
    try {
      JsonNode health =
          request(
              "GET",
              "/_cluster/health?wait_for_status=yellow&timeout=1s",
              null,
              Math.max(1500, props.getRequestTimeoutMs()),
              true);
      return health != null && !"red".equals(health.path("status").asText());
    } catch (RuntimeException e) {
      log.debug("Elasticsearch 未就绪：{}", e.getMessage(), e);
      return false;
    }
  }

  @Override
  public ProgramSearchResult search(ProgramSearchQuery query) { // 按关键词和筛选条件检索院校专业并返回分页结果。
    ObjectNode body = Jsons.MAPPER.createObjectNode();
    int from = (query.page() - 1) * query.pageSize();
    body.put("from", from);
    body.put("size", query.pageSize());
    body.put("track_total_hits", true);

    ObjectNode bool = body.putObject("query").putObject("bool");
    ArrayNode must = bool.putArray("must");
    ObjectNode multi = must.addObject();
    ObjectNode multiBody = multi.putObject("multi_match");
    multiBody.put("query", query.keyword());
    multiBody.put("type", "cross_fields");
    multiBody.put("operator", "and");
    ArrayNode fields = multiBody.putArray("fields");
    fields.add("schoolName^4");
    fields.add("programName^3");
    fields.add("major^3");
    fields.add("college^2");
    fields.add("researchDirection");

    ArrayNode filters = bool.putArray("filter");
    if (query.year() != null) filters.add(term("year", query.year()));
    // 保持原查询语义：major/school 是字面包含，不是分词匹配。
    if (query.major() != null) filters.add(wildcard("major.keyword", query.major()));
    if (query.school() != null) filters.add(wildcard("schoolName.keyword", query.school()));
    if (query.region() != null) filters.add(term("region", query.region()));
    if (query.difficulty() != null) filters.add(term("difficulty", query.difficulty()));
    if (query.score() != null) filters.add(scoreFilter(query.score()));

    ArrayNode sort = body.putArray("sort");
    sort.addObject().putObject("_score").put("order", "desc");
    sort.addObject().putObject("programId").put("order", "asc");

    JsonNode response =
        request(
            "POST",
            "/" + safeName(props.getIndexAlias()) + "/_search",
            body,
            props.getRequestTimeoutMs(),
            false);
    long total = 0;
    if (response != null) {
      JsonNode totalNode = response.path("hits").path("total");
      total = totalNode.isObject() ? totalNode.path("value").asLong() : totalNode.asLong();
    }
    ArrayNode items = Jsons.MAPPER.createArrayNode();
    if (response != null) {
      for (JsonNode hit : response.path("hits").path("hits")) {
        JsonNode program = hit.path("_source").path("program");
        if (!program.isObject()) {
          throw new SearchUnavailableException("索引文档缺少原始 program 字段");
        }
        items.add(program);
      }
    }
    return new ProgramSearchResult(items, total);
  }

  @Override
  public void createIndex(String index) { // 创建院校专业索引并设置字段映射。
    request(
        "PUT",
        "/" + safeName(index),
        ProgramSearchMapping.build(),
        props.getRequestTimeoutMs(),
        false);
  }

  @Override
  public void deleteIndex(String index) { // 删除指定搜索索引。
    request("DELETE", "/" + safeName(index), null, props.getRequestTimeoutMs(), true);
  }

  @Override
  public boolean indexExists(String index) { // 判断指定搜索索引是否存在。
    return request("GET", "/" + safeName(index), null, props.getRequestTimeoutMs(), true) != null;
  }

  @Override
  public int bulk(String index, List<ProgramDocument> upserts, List<String> deletes) { // 批量写入或删除专业文档并核对执行结果。
    if ((upserts == null || upserts.isEmpty()) && (deletes == null || deletes.isEmpty())) return 0;
    StringBuilder payload = new StringBuilder();
    int total = 0;
    try {
      if (upserts != null) {
        for (ProgramDocument document : upserts) {
          ObjectNode action = Jsons.MAPPER.createObjectNode();
          action.putObject("index").put("_id", document.id());
          payload
              .append(Jsons.MAPPER.writeValueAsString(action))
              .append('\n')
              .append(Jsons.MAPPER.writeValueAsString(document.document()))
              .append('\n');
          total++;
        }
      }
      if (deletes != null) {
        for (String id : deletes) {
          ObjectNode action = Jsons.MAPPER.createObjectNode();
          action.putObject("delete").put("_id", id);
          payload.append(Jsons.MAPPER.writeValueAsString(action)).append('\n');
          total++;
        }
      }
    } catch (IOException e) {
      throw new SearchUnavailableException("批量文档序列化失败", e);
    }
    JsonNode response =
        request(
            "POST",
            "/" + safeName(index) + "/_bulk?refresh=false",
            payload.toString(),
            props.getBulkTimeoutMs(),
            false);
    if (response != null && response.path("errors").asBoolean(false)) {
      int failed = 0;
      String reason = "";
      for (JsonNode item : response.path("items")) {
        JsonNode error = item.elements().next().path("error");
        if (!error.isMissingNode() && !error.isNull()) {
          failed++;
          if (reason.isEmpty()) reason = error.path("reason").asText(error.toString());
        }
      }
      throw new SearchBulkException(failed, total, reason);
    }
    return total;
  }

  @Override
  public void refresh(String index) { // 刷新索引使已写入的文档可被检索。
    request("POST", "/" + safeName(index) + "/_refresh", null, props.getRequestTimeoutMs(), false);
  }

  @Override
  public long count(String index) { // 查询指定索引的文档数量。
    JsonNode response =
        request("GET", "/" + safeName(index) + "/_count", null, props.getRequestTimeoutMs(), false);
    return response == null ? 0 : response.path("count").asLong();
  }

  @Override
  public void swapAlias(String alias, String newIndex) { // 原子切换专业搜索别名指向的索引。
    String aliasName = safeName(alias);
    JsonNode current =
        request("GET", "/_alias/" + aliasName, null, props.getRequestTimeoutMs(), true);
    ObjectNode body = Jsons.MAPPER.createObjectNode();
    ArrayNode actions = body.putArray("actions");
    if (current != null) {
      Iterator<String> names = current.fieldNames();
      while (names.hasNext()) {
        ObjectNode remove = actions.addObject().putObject("remove");
        remove.put("index", names.next());
        remove.put("alias", aliasName);
        remove.put("must_exist", false);
      }
    }
    ObjectNode add = actions.addObject().putObject("add");
    add.put("index", safeName(newIndex));
    add.put("alias", aliasName);
    request("POST", "/_aliases", body, props.getRequestTimeoutMs(), false);
  }

  @Override
  public boolean aliasPointsTo(String alias, String index) { // 检查搜索别名是否指向指定索引。
    JsonNode current =
        request("GET", "/_alias/" + safeName(alias), null, props.getRequestTimeoutMs(), true);
    return current != null && current.has(safeName(index));
  }

  private ObjectNode scoreFilter(double score) { // 构造分数筛选条件。
    ObjectNode filter = Jsons.MAPPER.createObjectNode();
    ObjectNode bool = filter.putObject("bool");
    ArrayNode should = bool.putArray("should");
    should.addObject().putObject("bool").putObject("must_not").putObject("exists").put("field", "scoreLine");
    should.addObject().putObject("range").putObject("scoreLine").put("lte", score);
    bool.put("minimum_should_match", 1);
    return filter;
  }

  private static ObjectNode term(String field, Object value) { // 构造字段精确匹配条件。
    ObjectNode node = Jsons.MAPPER.createObjectNode();
    node.putObject("term").set(field, Jsons.MAPPER.valueToTree(value));
    return node;
  }

  private static ObjectNode wildcard(String field, String value) { // 构造字段通配符匹配条件。
    ObjectNode params = Jsons.MAPPER.createObjectNode();
    params.put("value", "*" + escapeWildcard(value) + "*");
    params.put("case_insensitive", true);
    ObjectNode node = Jsons.MAPPER.createObjectNode();
    node.putObject("wildcard").set(field, params);
    return node;
  }

  /** 用户输入的 *、? 与反斜杠按字面匹配，避免被当作通配符放大查询。 */
  private static String escapeWildcard(String value) { // 用户输入的 *、? 与反斜杠按字面匹配，避免被当作通配符放大查询。
    return value.replace("\\", "\\\\").replace("*", "\\*").replace("?", "\\?");
  }

  private JsonNode request(
      String method, String path, Object body, int timeoutMs, boolean allowNotFound) { // 向 Elasticsearch 发送 HTTP 请求并处理响应。
    try {
      HttpRequest.Builder builder =
          HttpRequest.newBuilder(URI.create(base + path))
              .timeout(Duration.ofMillis(timeoutMs))
              .header("Accept", JSON);
      if (authorization != null) builder.header("Authorization", authorization);
      if (body == null) {
        builder.method(method, HttpRequest.BodyPublishers.noBody());
      } else {
        String payload =
            body instanceof String text ? text : Jsons.MAPPER.writeValueAsString(body);
        builder
            .header("Content-Type", JSON)
            .method(method, HttpRequest.BodyPublishers.ofString(payload, StandardCharsets.UTF_8));
      }
      HttpResponse<String> response =
          http.send(builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
      if (response.statusCode() == 404 && allowNotFound) return null;
      if (response.statusCode() >= 400) {
        String detail = response.body() == null ? "" : response.body();
        if (detail.length() > 300) detail = detail.substring(0, 300);
        if (response.statusCode() == 401 || response.statusCode() == 403) {
          throw new SearchUnavailableException(
              "Elasticsearch 认证失败（HTTP " + response.statusCode() + "）");
        }
        throw new SearchUnavailableException(
            "Elasticsearch 请求失败（HTTP " + response.statusCode() + "）：" + detail);
      }
      String text = response.body();
      return text == null || text.isBlank() ? null : Jsons.MAPPER.readTree(text);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new SearchUnavailableException("Elasticsearch 请求被中断", e);
    } catch (IOException e) {
      throw new SearchUnavailableException("Elasticsearch 连接失败：无法完成 HTTPS 请求", e);
    }
  }

  private SSLContext sslContext() { // 根据证书配置创建 HTTPS 安全上下文。
    if (!base.startsWith("https://")) return null;
    try {
      if (props.getCaCert() == null || props.getCaCert().isBlank()) return SSLContext.getDefault();
      String pem = Files.readString(Path.of(props.getCaCert()), StandardCharsets.US_ASCII);
      String encoded =
          pem.replace("-----BEGIN CERTIFICATE-----", "")
              .replace("-----END CERTIFICATE-----", "")
              .replaceAll("\\s", "");
      X509Certificate certificate =
          (X509Certificate)
              CertificateFactory.getInstance("X.509")
                  .generateCertificate(
                      new ByteArrayInputStream(Base64.getDecoder().decode(encoded)));
      KeyStore trustStore = KeyStore.getInstance(KeyStore.getDefaultType());
      trustStore.load(null, null);
      trustStore.setCertificateEntry("elasticsearch-ca", certificate);
      TrustManagerFactory factory =
          TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
      factory.init(trustStore);
      SSLContext context = SSLContext.getInstance("TLS");
      context.init(null, factory.getTrustManagers(), null);
      return context;
    } catch (Exception e) {
      throw new SearchUnavailableException("Elasticsearch CA 证书加载失败", e);
    }
  }

  private static String basicAuth(String username, String password) { // 生成 Elasticsearch HTTP 基本认证凭证。
    if (username == null || username.isBlank()) return null;
    String raw = username + ":" + (password == null ? "" : password);
    return "Basic " + Base64.getEncoder().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
  }

  private static String safeName(String name) { // 校验索引或别名名称以安全构造请求路径。
    if (name == null || !name.matches("[a-z0-9][a-z0-9._-]{0,254}")) {
      throw new IllegalArgumentException("非法的 Elasticsearch 索引或别名");
    }
    return name;
  }
}
