/**
 * 文件说明：院校专业目录 MyBatis 接口，在数据库中执行筛选、分页和推荐候选查询，减少全量 JSON 加载。
 */
package com.kaoyan.ai.persistence.mapper;

import java.util.List;
import org.apache.ibatis.annotations.Param;

/**
 * 院校列表只读取当前页，避免把整个 JSON 目录传入 JVM。
 * 院校专业目录 MyBatis 接口，在数据库中执行筛选、分页和推荐候选查询，减少全量 JSON 加载。
 * <p>持久化实现：SQL 和结果映射定义在 {@code src/main/resources/mapper/ProgramQueryMapper.xml}。 参数使用绑定方式传入；行锁和版本条件由具体语句决定。</p>
 */
public interface ProgramQueryMapper {
  /**
   * 查询programs记录。
   *
   * @return 与 SQL 条件匹配的结果列表，无匹配记录时为空列表
   */
  List<Integer> years(); // 查询programs记录。
  /**
   * 查询programs记录。SQL 绑定条件或写入字段包含 year。
   *
   * @param year 目录或历史证据所属年份
   * @return 与 SQL 条件匹配的结果列表，无匹配记录时为空列表
   */
  List<String> regions(@Param("year") int year); // 查询programs记录。
  /**
   * 查询programs记录。SQL 绑定条件或写入字段包含 year。
   *
   * @param year 目录或历史证据所属年份
   * @return 与 SQL 条件匹配的结果列表，无匹配记录时为空列表
   */
  List<String> majors(@Param("year") int year); // 查询programs记录。
  /**
   * 查询当前年份下出现过的学校名称，供个人主页「先选学校、再选专业」使用。
   *
   * @param year 目录或历史证据所属年份
   * @return 去重并按名称排序的学校列表
   */
  List<String> schools(@Param("year") int year); // 查询当前年份下出现过的学校名称，供个人主页「先选学校、再选专业」使用。
  /**
   * 查询programs、program_catalog_archive记录。SQL 绑定条件或写入字段包含 fromYear、year、major、region、code。
   *
   * @param fromYear 历史数据查询起始年份
   * @param year 目录或历史证据所属年份
   * @param majors 候选专业名称集合
   * @param codes 候选专业代码集合
   * @param regions 地区筛选集合
   * @return 与 SQL 条件匹配的结果列表，无匹配记录时为空列表
   */
  List<com.kaoyan.ai.persistence.entity.ProgramCatalogRow> recommendationRows(
      @Param("fromYear") int fromYear, @Param("year") int year,
      @Param("majors") List<String> majors, @Param("codes") List<String> codes,
      @Param("regions") List<String> regions); // 查询programs、program_catalog_archive记录。

  /**
   * 默认年份取目录条数最多的年份，避免只有几条记录的新年份成为默认筛选。
   * 查询programs记录。通过 SQL 限制结果数量或执行分页。
   *
   * @return SQL 条件匹配的记录数量或计数结果
   */
  Integer dominantYear(); // 默认年份取目录条数最多的年份，避免只有几条记录的新年份成为默认筛选。
  /**
   * 查询programs记录。
   *
   * @param year 目录或历史证据所属年份
   * @param major 专业名称筛选条件
   * @param region 地区名称筛选条件
   * @param difficulty 可选题目难度条件
   * @param score 学生作业或考试成绩
   * @param school 学校名称筛选条件
   * @return SQL 条件匹配的记录数量或计数结果
   */
  long count(@Param("year") int year, @Param("major") String major,
      @Param("region") String region, @Param("difficulty") String difficulty,
      @Param("score") Double score, @Param("school") String school); // 查询programs记录。

  /**
   * 查询programs记录。SQL 绑定条件或写入字段包含 limit、offset。通过 SQL 限制结果数量或执行分页。
   *
   * @param year 目录或历史证据所属年份
   * @param major 专业名称筛选条件
   * @param region 地区名称筛选条件
   * @param difficulty 可选题目难度条件
   * @param score 学生作业或考试成绩
   * @param offset 分页起始偏移量
   * @param limit 允许返回的最大条数
   * @return 与 SQL 条件匹配的结果列表，无匹配记录时为空列表
   */
  List<String> page(@Param("year") int year, @Param("major") String major,
      @Param("region") String region, @Param("difficulty") String difficulty,
      @Param("score") Double score, @Param("school") String school,
      @Param("offset") long offset, @Param("limit") int limit); // 查询programs记录。
}
