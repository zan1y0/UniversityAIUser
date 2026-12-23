/**
 * 文件说明：院校专业查询仓储，组织分页筛选、可选条件和推荐证据读取，并处理可用年份选择。
 */
package com.kaoyan.ai.repository.catalog;

import com.kaoyan.ai.repository.record.RecordRepository;

import static com.kaoyan.ai.common.util.Jsons.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.kaoyan.ai.mapper.catalog.ProgramQueryMapper;
import java.sql.SQLException;
import com.kaoyan.ai.model.catalog.query.ProgramFilterQuery;
import com.kaoyan.ai.model.catalog.query.ScoreGapRange;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.stereotype.Repository;

/**
 * 院校专业查询仓储，组织分页筛选、可选条件和推荐证据读取，并处理可用年份选择。
 * <p>职责边界：向业务层提供持久化操作，复用 Mapper 或 JDBC 访问数据库；与调用方共享 Spring 事务上下文。</p>
 * <p>主要协作依赖：{@code ProgramQueryMapper mapper}；{@code RecordRepository records}。</p>
 */

@Repository
public class ProgramQueryRepository {
  private final ProgramQueryMapper mapper;
  private final RecordRepository records;
  private final boolean mysql;

  /**
   * 创建ProgramQueryRepository实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
   *
   * @param mapper 当前组件使用的 MyBatis 映射接口
   * @param records 通用 JSON 业务记录仓储
   * @param source 请求来源、数据来源或推理来源标识
   * @throws SQLException 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */

  ////MySQL 下调用 Mapper，分别查询符合条件的总数和当前页专业列表
  public ProgramQueryRepository(ProgramQueryMapper mapper, RecordRepository records, DataSource source)
      throws SQLException { // 初始化ProgramQueryRepository，保存依赖或初始数据。
    this.mapper = mapper;
    this.records = records;
    try (var connection = source.getConnection()) {
      mysql = "MySQL".equals(connection.getMetaData().getDatabaseProductName());
    }
  }

  /**
   * 在数据库侧执行院校专业条件筛选、计数和分页，返回当前页及匹配总数。
   *
   * @param query 查询条件或查询参数 JSON
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  public ObjectNode search(JsonNode query) { // 在数据库侧执行院校专业条件筛选、计数和分页，返回当前页及匹配总数。
    int year = query.path("year").asInt();
    String major = query.has("major") ? query.path("major").asText() : null;
    String region = query.has("region") ? query.path("region").asText() : null;
    String difficulty = query.has("difficulty") ? query.path("difficulty").asText() : null;
    Double score = query.has("score") ? query.path("score").asDouble() : null;
    String school = query.has("school") ? query.path("school").asText() : null;
    boolean schoolExact = query.path("schoolExact").asBoolean(false);
    ScoreGapRange scoreGapRange = query.path("scoreGap").asBoolean(false)
        ? ScoreGapRange.of(score, difficulty) : null;
    // H2 仅用于小规模本地种子及契约测试，不依赖 MySQL JSON 函数和生成列。
    if (!mysql) {
      ObjectNode result = page(records.list("programs", "public").stream()
          .filter(p -> p.path("year").asInt() == year)
          .filter(p -> major == null || p.path("major").asText().contains(major))
          .filter(p -> region == null || p.path("region").asText().equals(region))
          .filter(p -> school == null || (schoolExact
              ? p.path("schoolName").asText().equals(school)
              : p.path("schoolName").asText().contains(school)))
          .filter(p -> scoreGapRange != null
              ? p.path("scoreLine").isNumber() && scoreGapRange.matches(p.path("scoreLine").asDouble())
              : (difficulty == null || p.path("difficulty").asText().equals(difficulty))
                  && (score == null || p.path("scoreLine").isNull() || p.path("scoreLine").asDouble() <= score))
          .toList(), query);
      return scoreGapRange == null ? result : withScoreGapTiers(result, score);
    }
    int page = query.path("page").asInt(1), size = query.path("pageSize").asInt(20);
    long offset = (long) (page - 1) * size;
    var condition = new ProgramFilterQuery(year, major, region, difficulty, score, school, offset, size, schoolExact, scoreGapRange);
    long total = mapper.count(condition);
    var items = arr();
    if (offset < total) {
      mapper.page(condition)
          .forEach(payload -> items.add(parse(payload)));
    }
    ObjectNode result = obj("items", items, "page", page, "pageSize", size, "total", total);
    return scoreGapRange == null ? result : withScoreGapTiers(result, score);
  }

  private ObjectNode withScoreGapTiers(ObjectNode result, double score) {
    var items = arr();
    for (JsonNode row : result.path("items")) {
      ObjectNode program = row.deepCopy();
      program.put("difficulty", ScoreGapRange.tier(score, program.path("scoreLine").asDouble()));
      items.add(program);
    }
    result.set("items", items);
    return result;
  }

  /**
   * 择校推荐批量数据，组合候选专业记录及按标识索引的原始证据。
   * <p>职责边界：向业务层提供持久化操作，复用 Mapper 或 JDBC 访问数据库；与调用方共享 Spring 事务上下文。</p>
   * <p>数据约定：这是不可变数据载体，构造后通过同名访问器读取各字段；业务校验由构造器或使用方负责。</p>
   *
   * @param programs 院校专业查询仓储
   * @param originals 按院校专业标识索引的原始目录证据
   */
  public record RecommendationData(List<ObjectNode> programs, Map<String, JsonNode> originals) {}

  /**
   * 按年份及候选专业条件批量读取推荐所需目录和原始证据，避免载入无关年份全量数据。
   *
   * @param year 目录或历史证据所属年份
   * @param majors 候选专业名称集合
   * @param codes 候选专业代码集合
   * @return 处理得到的 {@code RecommendationData} 对象，供调用链后续步骤使用
   */
  public RecommendationData recommendationData(int year, List<String> majors, List<String> codes) { // 按年份及候选专业条件批量读取推荐所需目录和原始证据，避免载入无关年份全量数据。
    return recommendationData(year, majors, codes, List.of());
  }
  /**
   * 按年份及候选专业条件批量读取推荐所需目录和原始证据，避免载入无关年份全量数据。
   *
   * @param year 目录或历史证据所属年份
   * @param majors 候选专业名称集合
   * @param codes 候选专业代码集合
   * @param regions 地区筛选集合
   * @return 处理得到的 {@code RecommendationData} 对象，供调用链后续步骤使用
   */
  public RecommendationData recommendationData(int year, List<String> majors, List<String> codes, List<String> regions) { // 按年份及候选专业条件批量读取推荐所需目录和原始证据，避免载入无关年份全量数据。
    if (!mysql) {
      var rows = records.list("programs", "public").stream()
          .filter(p -> p.path("year").asInt() >= year - 3 && p.path("year").asInt() <= year).toList();
      return new RecommendationData(rows, records.publicProgramOriginals());
    }
    List<ObjectNode> rows = new ArrayList<>();
    Map<String, JsonNode> originals = new HashMap<>();
    for (var row : mapper.recommendationRows(year - 3, year, majors, codes, regions)) {
      ObjectNode program = (ObjectNode) parse(row.payload());
      rows.add(program);
      if (row.original() != null) originals.put(program.path("id").asText(), parse(row.original()));
    }
    return new RecommendationData(rows, originals);
  }

  /**
   * 最新年份可能只导入了几条目录，默认挑目录条数最多的年份。
   * 选择目录数据较完整的默认年份，避免少量新年份记录挤占主要目录。
   *
   * @param years 待查询的目录年份集合
   * @return 本方法计算、读取或保存后返回的数值；单位和含义见方法说明
   */
  private int defaultYear(List<Integer> years) { // 最新年份可能只导入了几条目录，默认挑目录条数最多的年份。
    if (!mysql) return years.get(0);
    Integer dominant = mapper.dominantYear();
    return dominant == null || !years.contains(dominant) ? years.get(0) : dominant;
  }

  /**
   * 读取可选年份、地区和专业条件，供前端筛选表单使用。
   *
   * @param query 查询条件或查询参数 JSON
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  public ObjectNode options(JsonNode query) { // 读取可选年份、地区和专业条件，供前端筛选表单使用。
    List<ObjectNode> local = mysql ? List.of() : records.list("programs", "public");
    List<Integer> years = mysql ? mapper.years() : local.stream().map(p -> p.path("year").asInt())
        .distinct().sorted(Comparator.reverseOrder()).toList();
    if (years.isEmpty()) return obj("years", years, "selectedYear", null, "regions", arr(), "majors", arr(),
        "schools", arr(), "total", 0);
    int year = query.has("year") ? query.path("year").asInt() : defaultYear(years);
    var selected = local.stream().filter(p -> p.path("year").asInt() == year).toList();
    List<String> regions = mysql ? mapper.regions(year) : selected.stream().map(p -> p.path("region").asText()).distinct().sorted().toList();
    List<String> majors = mysql ? mapper.majors(year) : selected.stream().map(p -> p.path("major").asText()).distinct().sorted().toList();
    List<String> schools = mysql ? mapper.schools(year) : selected.stream().map(p -> p.path("schoolName").asText()).distinct().sorted().toList();
    return obj("years", years, "selectedYear", year, "regions", regions, "majors", majors,
        "schools", schools, "total", mysql ? mapper.count(new ProgramFilterQuery(year, null, null, null, null, null, 0, 0)) : selected.size());
  }
}
