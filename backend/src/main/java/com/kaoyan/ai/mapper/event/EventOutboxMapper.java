/**
 * 文件说明：事务事件 MyBatis 接口，保存 outbox 事件并按用户和游标读取待推送事件。
 */
package com.kaoyan.ai.mapper.event;

import com.kaoyan.ai.model.event.data.OutboxRecord;
import java.util.List;
import org.apache.ibatis.annotations.Param;

/**
 * SQL 定义见 resources/mapper/event/EventOutboxMapper.xml。
 * 事务事件 MyBatis 接口，保存 outbox 事件并按用户和游标读取待推送事件。
 * <p>持久化实现：SQL 和结果映射定义在 {@code src/main/resources/mapper/event/EventOutboxMapper.xml}。 参数使用绑定方式传入；行锁和版本条件由具体语句决定。</p>
 */
@org.apache.ibatis.annotations.Mapper
public interface EventOutboxMapper {

  /**
   * 写入event_outbox记录。SQL 绑定条件或写入字段包含 ownerId、eventType、payload。
   *
   * @param record 待保存或检查的业务记录
   * @return 数据库实际受影响的行数，调用方据此检查写入或并发条件是否成立
   */
  int insert(OutboxRecord record); // 写入event_outbox记录。
  /**
   * 更新event_outbox记录。SQL 绑定条件或写入字段包含 payload、id、owner。
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param owner 资源所属用户或 public 公开归属
   * @param payload 待保存或推送的 JSON 负载
   * @return 数据库实际受影响的行数，调用方据此检查写入或并发条件是否成立
   */
  int complete(@Param("id") long id, @Param("owner") String owner, @Param("payload") String payload); // 更新event_outbox记录。
  /**
   * 查询event_outbox记录。SQL 绑定条件或写入字段包含 owner。
   *
   * @param owner 资源所属用户或 public 公开归属
   * @return SQL 查询或写入的返回值（{@code long}）；未匹配时的空值由调用方按业务处理
   */
  long latest(@Param("owner") String owner); // 查询event_outbox记录。
  /**
   * 查询event_outbox记录。SQL 绑定条件或写入字段包含 owner、cursor。通过 SQL 限制结果数量或执行分页。
   *
   * @param owner 资源所属用户或 public 公开归属
   * @param cursor 已处理或已推送的最后一条记录序号
   * @return 与 SQL 条件匹配的结果列表，无匹配记录时为空列表
   */
  List<OutboxRecord> after(@Param("owner") String owner, @Param("cursor") long cursor); // 查询event_outbox记录。
}
