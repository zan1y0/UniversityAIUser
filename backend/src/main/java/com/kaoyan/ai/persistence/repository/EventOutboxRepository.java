/**
 * 文件说明：事务事件仓储，封装事件预留、负载补全和按用户游标读取，供 SSE 事件可靠推送使用。
 */
package com.kaoyan.ai.persistence.repository;

import static com.kaoyan.ai.common.Jsons.parse;

import com.fasterxml.jackson.databind.JsonNode;
import com.kaoyan.ai.persistence.entity.OutboxRecord;
import com.kaoyan.ai.persistence.mapper.EventOutboxMapper;
import java.util.List;
import org.springframework.stereotype.Repository;

/**
 * 事务事件仓储，封装事件预留、负载补全和按用户游标读取，供 SSE 事件可靠推送使用。
 * <p>职责边界：向业务层提供持久化操作，复用 Mapper 或 JDBC 访问数据库；与调用方共享 Spring 事务上下文。</p>
 * <p>主要协作依赖：{@code EventOutboxMapper mapper}。</p>
 */
@Repository
public class EventOutboxRepository {
  /**
   * 可按序号补发的事件值对象，包含事件序号、类型和 JSON 正文。
   * <p>职责边界：向业务层提供持久化操作，复用 Mapper 或 JDBC 访问数据库；与调用方共享 Spring 事务上下文。</p>
   * <p>数据约定：这是不可变数据载体，构造后通过同名访问器读取各字段；业务校验由构造器或使用方负责。</p>
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param type 事件或资源类型编码
   * @param payload 待保存或推送的 JSON 负载
   */
  public record Event(long id, String type, JsonNode payload) {}

  private final EventOutboxMapper mapper;

  /**
   * 创建EventOutboxRepository实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
   *
   * @param mapper 当前组件使用的 MyBatis 映射接口
   */
  public EventOutboxRepository(EventOutboxMapper mapper) { // 初始化EventOutboxRepository，保存依赖或初始数据。
    this.mapper = mapper;
  }

  /**
   * 为用户和事件类型预留一条 outbox 事件，返回后续补全负载使用的序号。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param type 事件或资源类型编码
   * @return 本方法计算、读取或保存后返回的数值；单位和含义见方法说明
   */
  public long reserve(String user, String type) { // 为用户和事件类型预留一条 outbox 事件，返回后续补全负载使用的序号。
    var record = new OutboxRecord();
    record.setOwnerId(user);
    record.setEventType(type);
    record.setPayload("{}");
    mapper.insert(record);
    if (record.getId() == null) throw new IllegalStateException("事件主键未返回");
    return record.getId();
  }

  /**
   * 按事件标识和用户归属补全已预留 outbox 事件的 JSON 负载。
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param owner 资源所属用户或 public 公开归属
   * @param payload 待保存或推送的 JSON 负载
   */
  public void complete(long id, String owner, JsonNode payload) { // 按事件标识和用户归属补全已预留 outbox 事件的 JSON 负载。
    if (mapper.complete(id, owner, payload.toString()) != 1)
      throw new IllegalStateException("事件记录不存在或归属不匹配");
  }

  /**
   * 读取指定用户当前最新事件序号，供 SSE 初始游标确定使用。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @return 本方法计算、读取或保存后返回的数值；单位和含义见方法说明
   */
  public long latest(String user) { // 读取指定用户当前最新事件序号，供 SSE 初始游标确定使用。
    return mapper.latest(user);
  }

  /**
   * 按用户及事件游标顺序读取后续事件，供 SSE 增量推送和重连补发。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param cursor 已处理或已推送的最后一条记录序号
   * @return 按方法条件整理的结果集合，元素及索引类型见方法签名
   */
  public List<Event> after(String user, long cursor) { // 按用户及事件游标顺序读取后续事件，供 SSE 增量推送和重连补发。
    return mapper.after(user, cursor).stream()
        .map(row -> new Event(row.getId(), row.getEventType(), parse(row.getPayload()))).toList();
  }
}
