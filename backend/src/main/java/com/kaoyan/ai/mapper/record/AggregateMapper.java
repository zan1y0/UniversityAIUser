/**
 * 文件说明：通用聚合表 MyBatis 接口，实现按用户归属的 JSON 资源查询、创建、版本更新和删除。
 */
package com.kaoyan.ai.mapper.record;

import com.kaoyan.ai.model.record.data.AggregateRecord;
import com.kaoyan.ai.model.record.query.AggregateTable;
import java.util.List;
import org.apache.ibatis.annotations.Param;

/**
 * SQL 定义见 resources/mapper/record/AggregateMapper.xml。
 * 通用聚合表 MyBatis 接口，实现按用户归属的 JSON 资源查询、创建、版本更新和删除。
 * <p>持久化实现：SQL 和结果映射定义在 {@code src/main/resources/mapper/record/AggregateMapper.xml}。 参数使用绑定方式传入；行锁和版本条件由具体语句决定。</p>
 */
@org.apache.ibatis.annotations.Mapper
public interface AggregateMapper {

  /**
   * 写入白名单动态聚合表记录。SQL 绑定条件或写入字段包含 row.id、row.ownerId、row.version、row.payload。
   *
   * @param table 白名单业务表名
   * @param row 从数据库或输入读取的记录
   * @return 数据库实际受影响的行数，调用方据此检查写入或并发条件是否成立
   */
  int insert(@Param("table") AggregateTable table, @Param("row") AggregateRecord row); // 写入白名单动态聚合表记录。
  /**
   * 查询白名单动态聚合表记录。SQL 绑定条件或写入字段包含 id、owner。
   *
   * @param table 白名单业务表名
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param owner 资源所属用户或 public 公开归属
   * @return SQL 查询或写入的返回值（{@code String}）；未匹配时的空值由调用方按业务处理
   */
  String findPayload(@Param("table") AggregateTable table, @Param("id") String id, @Param("owner") String owner); // 查询白名单动态聚合表记录。
  /**
   * 查询白名单动态聚合表记录。SQL 绑定条件或写入字段包含 id、owner。
   *
   * @param table 白名单业务表名
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param owner 资源所属用户或 public 公开归属
   * @return SQL 查询或写入的返回值（{@code Integer}）；未匹配时的空值由调用方按业务处理
   */
  Integer findVersion(@Param("table") AggregateTable table, @Param("id") String id, @Param("owner") String owner); // 查询白名单动态聚合表记录。
  /**
   * 查询白名单动态聚合表记录。SQL 绑定条件或写入字段包含 owner。
   *
   * @param table 白名单业务表名
   * @param owner 资源所属用户或 public 公开归属
   * @return 与 SQL 条件匹配的结果列表，无匹配记录时为空列表
   */
  List<String> findByOwner(@Param("table") AggregateTable table, @Param("owner") String owner); // 查询白名单动态聚合表记录。
  /**
   * 查询program_catalog_archive、programs记录。
   *
   * @return 与 SQL 条件匹配的结果列表，无匹配记录时为空列表
   */
  List<String> findPublicProgramOriginals(); // 查询program_catalog_archive、programs记录。
  /**
   * 更新白名单动态聚合表记录。SQL 绑定条件或写入字段包含 row.payload、row.version、row.id、row.ownerId、expected。
   *
   * @param table 白名单业务表名
   * @param row 从数据库或输入读取的记录
   * @param expected 用于判定的标准答案
   * @return 数据库实际受影响的行数，调用方据此检查写入或并发条件是否成立
   */
  int update(@Param("table") AggregateTable table, @Param("row") AggregateRecord row, @Param("expected") int expected); // 更新白名单动态聚合表记录。
  /**
   * 删除白名单动态聚合表记录。SQL 绑定条件或写入字段包含 id、owner。
   *
   * @param table 白名单业务表名
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param owner 资源所属用户或 public 公开归属
   * @return 数据库实际受影响的行数，调用方据此检查写入或并发条件是否成立
   */
  int delete(@Param("table") AggregateTable table, @Param("id") String id, @Param("owner") String owner); // 删除白名单动态聚合表记录。
  /**
   * 查询白名单动态聚合表记录。
   *
   * @param table 白名单业务表名
   * @return 与 SQL 条件匹配的结果列表，无匹配记录时为空列表
   */
  List<AggregateRecord> scan(@Param("table") AggregateTable table); // 查询白名单动态聚合表记录。
  /**
   * 查询jobs记录。通过 SQL 限制结果数量或执行分页。
   *
   * @return 与 SQL 条件匹配的结果列表，无匹配记录时为空列表
   */
  List<AggregateRecord> findQueuedJobs(); // 查询jobs记录。
}
