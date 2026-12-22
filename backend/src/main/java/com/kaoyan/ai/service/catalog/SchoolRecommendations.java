/**
 * 文件说明：择校推荐规则实现，匹配专业与报考条件，结合可用历史分数生成风险解释、排序和对比依据。
 */
package com.kaoyan.ai.service.catalog;

import static com.kaoyan.ai.common.util.Jsons.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.text.Normalizer;
import java.util.*;
import java.util.regex.Pattern;

/**
 * 择校推荐规则实现，匹配专业与报考条件，结合可用历史分数生成风险解释、排序和对比依据。
 * <p>调用方式：由接口执行器、Controller 或其他业务组件调用；带权限、事务和调度注解的方法以对应注解为执行边界。</p>
 */
public final class SchoolRecommendations {
  private static final int HISTORY_YEARS = 3;
  private static final int REACH_MINIMUM = -10;
  private static final int SAFETY_MINIMUM = 15;
  private static final Pattern PROGRAM_TITLE =
      Pattern.compile("^([0-9]{4}[0-9A-Z]{2})\\s+.+?\\s*·\\s*(?:(\\d+)\\s+)?(.+)$");
  private static final Pattern REGION_SUFFIX =
      Pattern.compile("(?:维吾尔自治区|壮族自治区|回族自治区|自治区|特别行政区|省|市)$");
  private static final Set<String> SPECIAL_EXAM_MODES = Set.of("单考", "单独考试", "推荐免试", "推免");

  private static final Set<String> COMPUTING =
      Set.of("0812", "0835", "0839", "085404", "085405", "085410", "085411", "085412", "1405");
  private static final Map<String, Set<String>> RELATED_CODES = Map.ofEntries(
      Map.entry("计算机科学与技术", COMPUTING),
      Map.entry("软件工程", COMPUTING),
      Map.entry("计算机技术", COMPUTING),
      Map.entry("网络工程", COMPUTING),
      Map.entry("网络空间安全", COMPUTING),
      Map.entry("人工智能", COMPUTING),
      Map.entry("数据科学与大数据技术", COMPUTING),
      Map.entry("信息安全", COMPUTING),
      Map.entry("教育学", Set.of("0401", "0451")),
      Map.entry("心理学", Set.of("0402", "0454")),
      Map.entry("汉语言文学", Set.of("0501", "045103")),
      Map.entry("法学", Set.of("0301", "035102")),
      Map.entry("经济学", Set.of("0201", "0202", "0251", "0252", "0254", "0255", "0256")),
      Map.entry("临床医学", Set.of("1002", "1051")),
      Map.entry("电气工程及其自动化", Set.of("0808", "085801")));

  /**
   * 院校专业跨年份对齐键，包含院校、地区、专业、院系和报考口径。
   * <p>数据约定：这是不可变数据载体，构造后通过同名访问器读取各字段；业务校验由构造器或使用方负责。</p>
   *
   * @param school 院校名称或标识
   * @param region 地区名称筛选条件
   * @param code 业务错误码或待验证编码
   * @param department 调用方传入的 {@code department}（类型 {@code String}），参与本方法说明的处理流程
   * @param studyMode 调用方传入的 {@code studyMode}（类型 {@code String}），参与本方法说明的处理流程
   * @param examMode 调用方传入的 {@code examMode}（类型 {@code String}），参与本方法说明的处理流程
   */
  private record ProgramKey(String school, String region, String code, String department,
                            String studyMode, String examMode) {}

  /**
   * 择校规则内部候选，组合公开目录、匹配键及原始导入证据。
   * <p>数据约定：这是不可变数据载体，构造后通过同名访问器读取各字段；业务校验由构造器或使用方负责。</p>
   *
   * @param data 当前流程的业务数据
   * @param key 业务键、缓存键或字段名称，按当前方法用途解释
   * @param departmentName 调用方传入的 {@code departmentName}（类型 {@code String}），参与本方法说明的处理流程
   * @param subjects 考试科目描述或候选科目集合
   * @param original 原始导入证据或修改前数据
   */
  private record Program(ObjectNode data, ProgramKey key, String departmentName, String subjects, JsonNode original) {
    /**
     * 取得候选专业记录的目录年份，供历史对齐和筛选使用。
     *
     * @return 本方法计算、读取或保存后返回的数值；单位和含义见方法说明
     */
    int year() { // 取得候选专业记录的目录年份，供历史对齐和筛选使用。
       return data.path("year").asInt(); }

    /**
     * 读取候选专业可用分数线数值，供风险评估使用。
     *
     * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
     */
    JsonNode scoreLine() { // 读取候选专业可用分数线数值，供风险评估使用。
       return data.path("scoreLine"); }
  }

  /**
   * 候选专业风险评估结果，记录可比较分数与风险解释等信息。
   * <p>数据约定：这是不可变数据载体，构造后通过同名访问器读取各字段；业务校验由构造器或使用方负责。</p>
   *
   * @param tier 调用方传入的 {@code tier}（类型 {@code String}），参与本方法说明的处理流程
   * @param reference 调用方传入的 {@code reference}（类型 {@code Double}），参与本方法说明的处理流程
   * @param gap 调用方传入的 {@code gap}（类型 {@code Double}），参与本方法说明的处理流程
   * @param samples 调用方传入的 {@code samples}（类型 {@code List<Program>}），参与本方法说明的处理流程
   * @param reason 管理员操作原因或风险解释
   * @param limitedScope 调用方传入的 {@code limitedScope}（类型 {@code boolean}），参与本方法说明的处理流程
   */
  private record Assessment(String tier, Double reference, Double gap, List<Program> samples,
                            String reason, boolean limitedScope) {}

  /**
   * 参与排序的择校候选及评估结果，供稳定排序和分页输出。
   * <p>数据约定：这是不可变数据载体，构造后通过同名访问器读取各字段；业务校验由构造器或使用方负责。</p>
   *
   * @param result 当前步骤返回的业务或模型结果
   * @param preference 用户地区、数学等报考偏好
   * @param score 学生作业或考试成绩
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   */
  private record Ranked(ObjectNode result, int preference, double score, String id) {}

  /**
   * 创建SchoolRecommendations实例，完成默认初始化；工具类的私有构造用于限制外部实例化。
   */
  private SchoolRecommendations() { // 限制工具类实例化。
  }

  /**
   * 根据用户本科专业及目标条件推导允许检索的候选专业名称。
   *
   * @param input 预测或择校规则的完整输入
   * @return 按方法条件整理的结果集合，元素及索引类型见方法签名
   */
  public static List<String> candidateMajors(JsonNode input) { // 根据用户本科专业及目标条件推导允许检索的候选专业名称。
    return List.of(majorName(input.path("targetMajor").asText(input.path("undergraduateMajor").asText())));
  }

  /**
   * 根据专业关联规则生成候选专业代码范围，缩小数据库检索集合。
   *
   * @param input 预测或择校规则的完整输入
   * @return 按方法条件整理的结果集合，元素及索引类型见方法签名
   */
  public static List<String> candidateCodes(JsonNode input) { // 根据专业关联规则生成候选专业代码范围，缩小数据库检索集合。
    String target = majorName(input.path("targetMajor").asText());
    if (!target.isEmpty()) return target.matches("[0-9]{4}[0-9a-z]{0,2}") ? List.of(target) : List.of();
    return new ArrayList<>(RELATED_CODES.getOrDefault(majorName(input.path("undergraduateMajor").asText()), Set.of()));
  }
  /**
   * 规范化用户地区偏好并生成候选地区集合。
   *
   * @param input 预测或择校规则的完整输入
   * @return 按方法条件整理的结果集合，元素及索引类型见方法签名
   */
  public static List<String> candidateRegions(JsonNode input) { // 规范化用户地区偏好并生成候选地区集合。
    List<String> regions = new ArrayList<>();
    input.path("regions").forEach(value -> regions.add(regionName(value.asText())));
    return regions;
  }

  /**
   * 筛选匹配报考条件的目录，结合历史证据评估风险并分页返回推荐及解释。
   *
   * @param input 预测或择校规则的完整输入
   * @param records 通用 JSON 业务记录仓储
   * @param originals 按院校专业标识索引的原始目录证据
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  public static ObjectNode recommend(JsonNode input, List<ObjectNode> records, Map<String, JsonNode> originals) { // 筛选匹配报考条件的目录，结合历史证据评估风险并分页返回推荐及解释。
    String undergraduate = majorName(input.path("undergraduateMajor").asText());
    String target = majorName(input.path("targetMajor").asText());
    require(!undergraduate.isEmpty(), "请填写本科专业");
    require(!input.has("estimatedScore") || input.path("estimatedScore").asDouble() <= input.path("scoreScale").asInt(500),
        "预估分不能超过所选总分制");
    if (input.has("targetMajor")) require(!target.isEmpty(), "请填写目标招生专业");
    int year = input.path("year").asInt();
    Set<String> regions = new HashSet<>();
    input.path("regions").forEach(region -> regions.add(regionName(region.asText())));
    String preferredTier = switch (input.path("difficulty").asText()) {
      case "easy" -> "safety";
      case "hard" -> "reach";
      default -> "match";
    };

    List<Program> programs = records.stream()
        .filter(row -> row.path("year").asInt() >= year - HISTORY_YEARS
            && row.path("year").asInt() <= year)
        .map(row -> program(row, originals.getOrDefault(row.path("id").asText(), row)))
        .toList();
    Map<ProgramKey, List<Program>> history = new HashMap<>();
    for (Program program : programs) {
      if (program.year() < year && program.scoreLine().isNumber() && hasIdentity(program.key())) {
        history.computeIfAbsent(program.key(), key -> new ArrayList<>()).add(program);
      }
    }

    List<Ranked> results = new ArrayList<>();
    Set<String> seenPrograms = new HashSet<>();
    for (Program program : programs) {
      if (program.year() != year || (!regions.isEmpty() && !regions.contains(program.key().region()))) continue;
      if (SPECIAL_EXAM_MODES.contains(program.key().examMode())) continue;
      int majorMatch = matchMajor(program, undergraduate, target);
      if (majorMatch == 0) continue;
      if (!input.path("studyMode").asText().isEmpty()
          && !normalize(input.path("studyMode").asText()).equals(program.key().studyMode())) continue;
      if (!matchesMath(program.subjects(), input.path("mathExam").asText("any"))) continue;
      if (scale(program) != null && scale(program) != input.path("scoreScale").asInt(500)) continue;
      String displayKey =
          normalize(program.data().path("schoolName").asText())
              + "|"
              + normalize(program.data().path("programName").asText());
      if (!seenPrograms.add(displayKey)) continue;
      ObjectNode result = describe(input, program, history.getOrDefault(program.key(), List.of()), majorMatch);
      int preference = switch (result.path("tier").asText()) {
        case "pending" -> 2;
        case "highRisk" -> 3;
        default -> result.path("tier").asText().equals(preferredTier) ? 0 : 1;
      };
      results.add(new Ranked(result, preference, result.path("matchScore").isNumber() ? result.path("matchScore").asDouble() : -1,
          program.data().path("id").asText()));
    }
    results.sort(Comparator.comparingInt(Ranked::preference)
        .thenComparing(Comparator.comparingDouble(Ranked::score).reversed())
        .thenComparing(Ranked::id));
    var output = page(results.stream().map(Ranked::result).toList(), input);
    Map<String, Long> tiers = new LinkedHashMap<>();
    for (String tier : List.of("reach", "match", "safety", "highRisk", "pending"))
      tiers.put(tier, results.stream().filter(row -> row.result().path("tier").asText().equals(tier)).count());
    output.set("tierCounts", MAPPER.valueToTree(tiers));
    output.put("year", year);
    output.put("message", results.isEmpty() ? "没有符合条件的招生专业，请放宽地区、目标专业或考试科目条件。"
        : "按目标梯度优先，再综合专业匹配、分差、历史完整度和分数线波动排序。");
    return output;
  }

  /**
   * 对单个候选专业对齐历史口径、检查缺失数据并生成推荐评估信息。
   *
   * @param input 预测或择校规则的完整输入
   * @param data 当前流程的业务数据
   * @param records 通用 JSON 业务记录仓储
   * @param originals 按院校专业标识索引的原始目录证据
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  public static ObjectNode analyze(JsonNode input, ObjectNode data, List<ObjectNode> records, Map<String, JsonNode> originals) { // 对单个候选专业对齐历史口径、检查缺失数据并生成推荐评估信息。
    Program current = program(data, originals.getOrDefault(data.path("id").asText(), data));
    List<Program> history = records.stream().map(row -> program(row, originals.getOrDefault(row.path("id").asText(), row)))
        .filter(row -> row.year() < current.year() && row.year() >= current.year() - HISTORY_YEARS
            && hasIdentity(current.key()) && current.key().equals(row.key()) && row.scoreLine().isNumber()).toList();
    String undergraduate = majorName(input.path("undergraduateMajor").asText(data.path("major").asText()));
    int match = matchMajor(current, undergraduate, majorName(input.path("targetMajor").asText()));
    return describe(input, current, history, match);
  }

  /**
   * 将候选专业及评估结果转换为可展示的推荐说明。
   *
   * @param input 预测或择校规则的完整输入
   * @param program 院校专业目录数据
   * @param history 历史作答或历史年度数据
   * @param majorMatch 专业匹配规则结果
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  private static ObjectNode describe(JsonNode input, Program program, List<Program> history, int majorMatch) { // 将候选专业及评估结果转换为可展示的推荐说明。
    Assessment a = assess(program, history, input.path("estimatedScore"));
    List<Program> samples = a.samples();
    Double volatility = samples.size() < 2 ? null : samples.stream().mapToDouble(p -> p.scoreLine().asDouble()).max().orElseThrow()
        - samples.stream().mapToDouble(p -> p.scoreLine().asDouble()).min().orElseThrow();
    Double change = samples.size() < 2 ? null : samples.get(samples.size()-1).scoreLine().asDouble()
        - samples.get(samples.size()-2).scoreLine().asDouble();
    List<String> risks = new ArrayList<>(), missing = new ArrayList<>(), reasons = new ArrayList<>();
    reasons.add(majorMatch == 2 ? "符合所填专业方向" : majorMatch == 1 ? "属于本科专业的相关报考方向" : "按选中专业进行对比");
    reasons.add(a.reason());
    if (a.gap() != null) reasons.add("预估总分较参考线" + (a.gap() >= 0 ? "高 " : "低 ") + number(Math.abs(a.gap())) + " 分");
    if (samples.isEmpty()) missing.add("scoreLine");
    if (samples.stream().filter(p -> p.year() < program.year()).count() < 2) missing.add("historicalScores");
    if (!samples.isEmpty() && program.year() - samples.get(samples.size()-1).year() > 1) {
      missing.add("recentHistory"); risks.add("最近可参考复试线距招生年份超过一年，需核对更新的公告");
    }
    if (!program.data().path("enrollment").isNumber()) missing.add("enrollment");
    if (!program.data().path("admissionRatio").isNumber()) missing.add("admissionRatio");
    if (program.subjects().isEmpty()) missing.add("examSubjects");
    if (program.key().studyMode().isEmpty()) missing.add("studyMode");
    if (scale(program) == null) missing.add("scoreScale");
    if (samples.size() == 1) risks.add("仅有一年可参考复试线，不能据此判断趋势");
    if (samples.isEmpty()) risks.add("缺少同口径复试线，暂不判断分数档位");
    if (a.limitedScope()) risks.add("部分考试科目或学习方式未收录，请先核对考试口径");
    if (volatility != null && volatility >= 15) risks.add("已收录复试线波动 " + number(volatility) + " 分，建议预留更大分数余量");
    if (change != null && change >= 10) risks.add("最近两次已收录复试线提高 " + number(change) + " 分");
    if (a.gap() != null && a.gap() < 0) risks.add("预估总分尚未达到参考线，请结合单科线与复试要求调整目标");
    String undergraduate = majorName(input.path("undergraduateMajor").asText(program.data().path("major").asText()));
    if (majorMatch == 1 || !undergraduate.equals(majorName(program.data().path("major").asText())))
      risks.add("本科与招生专业不同，需核对跨专业报考和加试要求");
    if (missing.contains("admissionRatio")) risks.add("报录比未收录，不能据此推算个人录取概率");
    if (!program.data().path("sources").isArray() || program.data().path("sources").isEmpty()) {
      missing.add("sources"); risks.add("当前目录记录没有可核验来源");
    }
    Integer enrollmentChange = null;
    JsonNode currentEnrollment = program.original().path("enrollmentExam");
    if (currentEnrollment.isIntegralNumber() && !samples.isEmpty()) {
      JsonNode previous = samples.get(samples.size()-1).original().path("enrollmentExam");
      if (samples.get(samples.size()-1).year() < program.year() && previous.isIntegralNumber())
        enrollmentChange = currentEnrollment.asInt() - previous.asInt();
    }
    if (enrollmentChange != null && enrollmentChange < 0) risks.add("同口径统考计划较最近已收录年份减少 " + -enrollmentChange + " 人");
    if (currentEnrollment.isNumber() && currentEnrollment.asInt() == 0) risks.add("目录列出的统考计划为0，请核实是否有可报考名额");
    double majorFit = majorMatch == 2 ? 100 : majorMatch == 1 ? 70 : 40;
    double targetGap = switch (input.path("difficulty").asText("medium")) { case "easy" -> 25; case "hard" -> -5; default -> 7; };
    Double scoreFit = a.gap() == null ? null : Math.max(0, 100 - Math.abs(a.gap() - targetGap) * 2);
    double evidence = Math.max(0, Math.min(100, samples.size() * 30 + 10) - (a.limitedScope() ? 20 : 0) - (missing.contains("sources") ? 30 : 0));
    Double stability = volatility == null ? null : Math.max(0, 100 - volatility * 3);
    Double matchScore = scoreFit == null ? null : round((majorFit * .3 + scoreFit * .4 + evidence * .2 + (stability == null ? 0 : stability * .1)) / (stability == null ? .9 : 1));
    var factors = arr(obj("name", "专业匹配", "score", majorFit, "weight", 30),
        obj("name", "分数与偏好匹配", "score", scoreFit == null ? null : round(scoreFit), "weight", 40),
        obj("name", "历史数据完整度", "score", round(evidence), "weight", 20),
        obj("name", "分数线稳定度", "score", stability == null ? null : round(stability), "weight", 10));
    return obj("program", program.data(), "matchScore", matchScore, "tier", a.tier(),
        "studyMode", nullable(program.key().studyMode()), "examSubjects", nullable(program.original().path("examSubjects").asText()),
        "degreeType", nullable(program.original().path("degreeType").asText()), "scoreScale", scale(program),
        "referenceScore", a.reference(), "scoreGap", a.gap(), "scoreVolatility", volatility, "scoreChange", change,
        "enrollmentChange", enrollmentChange, "enrollmentBasis", nullable(program.original().path("enrollmentBasis").asText()),
        "dataQuality", samples.size() >= 2 && !a.limitedScope() && !missing.contains("sources") && !missing.contains("recentHistory") ? "sufficient" : "limited",
        "scoreHistory", samples.stream().map(sample -> obj("year", sample.year(), "scoreLine", sample.scoreLine(), "sources", sample.data().path("sources"))).toList(),
        "factors", factors, "missingFields", missing, "reasons", reasons, "risks", risks.stream().limit(10).toList());
  }

  /**
   * 按业务需要对数值做展示精度处理。
   *
   * @param value 待校验、转换或保存的值
   * @return 本方法计算、读取或保存后返回的数值；单位和含义见方法说明
   */
  private static double round(double value) { // 按业务需要对数值做展示精度处理。
     return Math.round(value * 10) / 10.0; }
  /**
   * 从 JSON 中提取可用数值，供分数与比例等规则计算。
   *
   * @param value 待校验、转换或保存的值
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   */
  private static String number(double value) { // 从 JSON 中提取可用数值，供分数与比例等规则计算。
     return String.format(Locale.ROOT, "%.1f", value).replaceAll("\\.0$", ""); }
  /**
   * 将缺失或不可用值转换为明确的可空表示，避免伪造默认数据。
   *
   * @param value 待校验、转换或保存的值
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   */
  private static String nullable(String value) { // 将缺失或不可用值转换为明确的可空表示，避免伪造默认数据。
     return value.isBlank() ? null : value; }
  /**
   * 读取并核对分数满分口径，避免直接比较不同总分制的分数。
   *
   * @param p 当前候选专业或 JSON 数据
   * @return 本方法计算、读取或保存后返回的数值；单位和含义见方法说明
   */
  private static Integer scale(Program p) { // 读取并核对分数满分口径，避免直接比较不同总分制的分数。
    if (hasSubjectCode(p.subjects(), "199") || p.key().code().startsWith("125")) return 300;
    if (!p.subjects().isEmpty()) return 500;
    return null;
  }
  /**
   * 根据明确的考试科目信息匹配数学要求，未知科目不推断为已满足。
   *
   * @param subjects 考试科目描述或候选科目集合
   * @param preference 用户地区、数学等报考偏好
   * @return 对应检查是否满足；true 表示满足，false 表示不满足
   */
  private static boolean matchesMath(String subjects, String preference) { // 根据明确的考试科目信息匹配数学要求，未知科目不推断为已满足。
    return switch (preference) {
      case "math1" -> hasSubjectCode(subjects, "301") || subjects.contains("数学(一)");
      case "math2" -> hasSubjectCode(subjects, "302") || subjects.contains("数学(二)");
      case "math3" -> hasSubjectCode(subjects, "303") || subjects.contains("数学(三)");
      default -> true;
    };
  }
  /**
   * 检查考试科目文本中是否包含指定科目代码。
   *
   * @param subjects 考试科目描述或候选科目集合
   * @param code 业务错误码或待验证编码
   * @return 对应检查是否满足；true 表示满足，false 表示不满足
   */
  private static boolean hasSubjectCode(String subjects, String code) { // 检查考试科目文本中是否包含指定科目代码。
    return Pattern.compile("(?<![0-9])" + code + "(?![0-9])").matcher(subjects).find();
  }

  /**
   * 结合用户成绩、可比较历史分数及稳定性生成冲稳保风险判断和解释。
   *
   * @param program 院校专业目录数据
   * @param history 历史作答或历史年度数据
   * @param estimatedScore 用户预计考试分数
   * @return 处理得到的 {@code Assessment} 对象，供调用链后续步骤使用
   */
  private static Assessment assess(Program program, List<Program> history, JsonNode estimatedScore) { // 结合用户成绩、可比较历史分数及稳定性生成冲稳保风险判断和解释。
    // For a year with several published lines at the same scope, use the highest line.
    Map<Integer, Program> byYear = new TreeMap<>();
    for (Program row : history) {
      if (!program.subjects().isEmpty() && !row.subjects().isEmpty()
          && !program.subjects().equals(row.subjects())) continue;
      byYear.merge(row.year(), row, (first, second) ->
          first.scoreLine().asDouble() >= second.scoreLine().asDouble() ? first : second);
    }
    List<Program> samples = byYear.isEmpty() && program.scoreLine().isNumber()
        ? List.of(program) : List.copyOf(byYear.values());
    if (samples.isEmpty()) {
      return new Assessment("pending", null, null, samples, "暂无同院系、专业和学习方式的可参考复试线", false);
    }
    double[] scores = samples.stream().mapToDouble(row -> row.scoreLine().asDouble()).sorted().toArray();
    double reference = (scores[(scores.length - 1) / 2] + scores[scores.length / 2]) / 2;
    String basis = byYear.isEmpty() ? "采用当年已公布的复试线" : "采用近三年内已收录的复试线中位数";
    boolean limitedScope = program.key().studyMode().isEmpty() || program.subjects().isEmpty()
        || samples.stream().anyMatch(sample -> sample.subjects().isEmpty());
    if (!estimatedScore.isNumber()) {
      return new Assessment("pending", reference, null, samples, basis + "，填写预估初试总分后可分档", limitedScope);
    }
    double gap = estimatedScore.asDouble() - reference;
    String tier = gap >= Math.max(SAFETY_MINIMUM, scores[scores.length - 1] - reference + 10) ? "safety"
        : gap >= 0 ? "match" : gap >= REACH_MINIMUM ? "reach" : "highRisk";
    return new Assessment(tier, reference, gap, samples, basis, limitedScope);
  }

  /**
   * 解析目录聚合字段及原始证据，生成内部推荐候选对象。
   *
   * @param data 当前流程的业务数据
   * @param original 原始导入证据或修改前数据
   * @return 处理得到的 {@code Program} 对象，供调用链后续步骤使用
   */
  private static Program program(ObjectNode data, JsonNode original) { // 解析目录聚合字段及原始证据，生成内部推荐候选对象。
    String title = Normalizer.normalize(data.path("programName").asText(), Normalizer.Form.NFKC).strip();
    var titleParts = PROGRAM_TITLE.matcher(title);
    boolean codedTitle = titleParts.matches();
    String code = original.path("majorCode").asText(codedTitle ? titleParts.group(1) : "");
    String departmentName = original.path("department").asText(codedTitle ? titleParts.group(3) : "");
    String deptCode = original.path("departmentCode").asText(codedTitle ? titleParts.group(2) : "");
    String department = deptCode == null || deptCode.isBlank() ? normalize(departmentName) : deptCode.strip();
    ProgramKey key = new ProgramKey(normalize(data.path("schoolName").asText()),
        regionName(data.path("region").asText()), code.strip(), department,
        normalize(original.path("studyMode").asText()), normalize(original.path("examMode").asText()));
    return new Program(data, key, normalize(departmentName), normalize(original.path("examSubjects").asText()), original);
  }

  /**
   * 检查目录记录是否具备可以跨年份匹配的关键身份字段。
   *
   * @param key 业务键、缓存键或字段名称，按当前方法用途解释
   * @return 对应检查是否满足；true 表示满足，false 表示不满足
   */
  private static boolean hasIdentity(ProgramKey key) { // 检查目录记录是否具备可以跨年份匹配的关键身份字段。
    return !key.school().isEmpty() && !key.code().isEmpty() && !key.department().isEmpty();
  }

  /**
   * 比较规范化专业名称或代码与候选条件的匹配关系。
   *
   * @param program 院校专业目录数据
   * @param undergraduate 用户本科专业信息
   * @param target 操作目标、接收对象或目标 JSON 节点
   * @return 本方法计算、读取或保存后返回的数值；单位和含义见方法说明
   */
  private static int matchMajor(Program program, String undergraduate, String target) { // 比较规范化专业名称或代码与候选条件的匹配关系。
    String programMajor = majorName(program.data().path("major").asText());
    String code = program.key().code();
    if (!target.isEmpty()) return target.equals(programMajor) || target.equalsIgnoreCase(code)
        || (target.matches("[0-9]{4}") && code.startsWith(target)) ? 2 : 0;
    if (undergraduate.equals(programMajor) || undergraduate.equalsIgnoreCase(code)) return 2;
    Set<String> related = RELATED_CODES.getOrDefault(undergraduate, Set.of());
    if (related.stream().anyMatch(code::startsWith)) return 1;
    if (related == COMPUTING && code.equals("085400")
        && (program.departmentName().contains("计算机") || program.departmentName().contains("软件")
            || program.departmentName().contains("人工智能"))) return 1;
    return 0;
  }

  /**
   * 从目录字段或标题中提取规范专业名称。
   *
   * @param value 待校验、转换或保存的值
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   */
  private static String majorName(String value) { // 从目录字段或标题中提取规范专业名称。
    String name = normalize(value);
    return switch (name) {
      case "计算机", "计科" -> "计算机科学与技术";
      case "软工" -> "软件工程";
      default -> name;
    };
  }

  /**
   * 统一地区名称并去除约定行政区后缀，供地区匹配使用。
   *
   * @param value 待校验、转换或保存的值
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   */
  private static String regionName(String value) { // 统一地区名称并去除约定行政区后缀，供地区匹配使用。
    return REGION_SUFFIX.matcher(normalize(value)).replaceFirst("");
  }

  /**
   * 规范化 Unicode、空白及相关文本格式，减少同义格式导致的匹配偏差。
   *
   * @param value 待校验、转换或保存的值
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   */
  private static String normalize(String value) { // 规范化 Unicode、空白及相关文本格式，减少同义格式导致的匹配偏差。
    return Normalizer.normalize(value, Normalizer.Form.NFKC).replaceAll("\\s+", "").toLowerCase(Locale.ROOT);
  }
}
