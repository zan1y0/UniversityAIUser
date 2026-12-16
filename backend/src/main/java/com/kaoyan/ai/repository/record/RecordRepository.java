/**
 * 文件说明：通用 JSON 聚合仓储，通过 MyBatis 封装资源读写、用户归属检查及乐观锁版本控制。
 */
package com.kaoyan.ai.repository.record;

import static com.kaoyan.ai.common.util.Jsons.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.kaoyan.ai.common.exception.ApiException;
import com.kaoyan.ai.model.record.data.AggregateRecord;
import com.kaoyan.ai.model.record.query.AggregateTable;
import com.kaoyan.ai.mapper.record.AggregateMapper;
import com.kaoyan.ai.mapper.auth.UserAccountMapper;
import java.util.*;
import org.springframework.stereotype.Repository;

/**
 * 聚合持久化适配层：保留既有 JSON、归属约束、乐观锁和事务语义。
 * 通用 JSON 聚合仓储，通过 MyBatis 封装资源读写、用户归属检查及乐观锁版本控制。
 * <p>职责边界：向业务层提供持久化操作，复用 Mapper 或 JDBC 访问数据库；与调用方共享 Spring 事务上下文。</p>
 * <p>主要协作依赖：{@code AggregateMapper mapper}；{@code UserAccountMapper users}。</p>
 */
@Repository
public class RecordRepository {
  public static final Set<String> TABLES = AggregateTable.NAMES;
  private final AggregateMapper mapper;
  private final UserAccountMapper users;

  /**
   * 创建RecordRepository实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
   *
   * @param mapper 当前组件使用的 MyBatis 映射接口
   * @param users 用户标识集合
   */
  public RecordRepository(
      AggregateMapper mapper, UserAccountMapper users) { // 初始化RecordRepository，保存依赖或初始数据。
    this.mapper = mapper;
    this.users = users;
  }

  /**
   * 在白名单聚合表中创建用户所属 JSON 资源，保存资源标识、版本和完整业务负载。
   *
   * @param table 白名单业务表名
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param owner 资源所属用户或 public 公开归属
   * @param payload 待保存或推送的 JSON 负载
   */
  public void create(String table, String id, String owner, JsonNode payload) { // 在白名单聚合表中创建用户所属 JSON 资源，保存资源标识、版本和完整业务负载。
    mapper.insert(
        new AggregateTable(table),
        new AggregateRecord(id, owner, payload.path("version").asInt(1), payload.toString()));
  }

  /**
   * 按资源 ID 和所属用户读取 JSON 记录，缺失或不属于该用户时返回资源不存在。
   *
   * @param table 白名单业务表名
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param owner 资源所属用户或 public 公开归属
   * @return 属于指定用户的资源 JSON；不存在或归属不符时抛出资源不存在错误
   */
  public ObjectNode get(String table, String id, String owner) { // 按资源 ID 和所属用户读取 JSON 记录，缺失或不属于该用户时返回资源不存在。
    String payload = mapper.findPayload(new AggregateTable(table), id, owner);
    if (payload == null) throw ApiException.missing();
    return (ObjectNode) parse(payload);
  }

  /**
   * 以 public 归属读取公开目录资源，复用同一资源读取校验。
   *
   * @param table 白名单业务表名
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  public ObjectNode publicGet(String table, String id) { // 以 public 归属读取公开目录资源，复用同一资源读取校验。
    return get(table, id, "public");
  }

  /**
   * 按表名、资源和归属查询可选 JSON 记录，不存在时返回空 Optional。
   *
   * @param table 白名单业务表名
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param owner 资源所属用户或 public 公开归属
   * @return 属于指定用户的可选资源；未匹配时为空 Optional
   */
  public Optional<ObjectNode> find(String table, String id, String owner) { // 按表名、资源和归属查询可选 JSON 记录，不存在时返回空 Optional。
    String payload = mapper.findPayload(new AggregateTable(table), id, owner);
    return payload == null ? Optional.empty() : Optional.of((ObjectNode) parse(payload));
  }

  /**
   * 读取指定归属的资源列表，调用者须明确传入当前用户或公开归属。
   *
   * @param table 白名单业务表名
   * @param owner 资源所属用户或 public 公开归属
   * @return 按方法条件整理的结果集合，元素及索引类型见方法签名
   */
  public List<ObjectNode> list(String table, String owner) { // 读取指定归属的资源列表，调用者须明确传入当前用户或公开归属。
    return mapper.findByOwner(new AggregateTable(table), owner).stream()
        .map(value -> (ObjectNode) parse(value))
        .toList();
  }

  /**
   * 批量取得公开院校专业的原始导入证据，供择校解释和目录追溯。
   *
   * @return 按方法条件整理的结果集合，元素及索引类型见方法签名
   */
  public Map<String, JsonNode> publicProgramOriginals() { // 批量取得公开院校专业的原始导入证据，供择校解释和目录追溯。
    Map<String, JsonNode> originals = new HashMap<>();
    for (String payload : mapper.findPublicProgramOriginals()) {
      JsonNode original = parse(payload);
      originals.put(original.path("id").asText(), original);
    }
    return originals;
  }

  /**
   * 读取指定资源当前版本，供乐观锁及并发状态判断使用。
   *
   * @param table 白名单业务表名
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param owner 资源所属用户或 public 公开归属
   * @return 本方法计算、读取或保存后返回的数值；单位和含义见方法说明
   */
  public int version(String table, String id, String owner) { // 读取指定资源当前版本，供乐观锁及并发状态判断使用。
    Integer version = mapper.findVersion(new AggregateTable(table), id, owner);
    if (version == null) throw ApiException.missing();
    return version;
  }

  /**
   * 按期望版本执行更新，版本不一致时拒绝覆盖，维护资源归属与乐观锁语义。
   * <p>业务拒绝：VERSION_CONFLICT：资源已被更新，请刷新。</p>
   *
   * @param table 白名单业务表名
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param owner 资源所属用户或 public 公开归属
   * @param data 当前流程的业务数据
   * @param expected 用于判定的标准答案
   */
  public void update(String table, String id, String owner, ObjectNode data, int expected) { // 按期望版本执行更新，版本不一致时拒绝覆盖，维护资源归属与乐观锁语义。
    int changed =
        mapper.update(
            new AggregateTable(table),
            new AggregateRecord(
                id, owner, data.path("version").asInt(expected + 1), data.toString()),
            expected);
    if (changed != 1) throw new ApiException(409, "VERSION_CONFLICT", "资源已被更新，请刷新");
  }

  /**
   * 按业务提供的新 JSON 负载替换资源，并复用版本与归属约束。
   *
   * @param table 白名单业务表名
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param owner 资源所属用户或 public 公开归属
   * @param data 当前流程的业务数据
   */
  public void replace(String table, String id, String owner, ObjectNode data) { // 按业务提供的新 JSON 负载替换资源，并复用版本与归属约束。
    update(table, id, owner, data, version(table, id, owner));
  }

  /**
   * 按资源及用户归属删除记录，避免删除其他用户的数据。
   *
   * @param table 白名单业务表名
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param owner 资源所属用户或 public 公开归属
   */
  public void delete(String table, String id, String owner) { // 按资源及用户归属删除记录，避免删除其他用户的数据。
    if (mapper.delete(new AggregateTable(table), id, owner) != 1) throw ApiException.missing();
  }

  /**
   * 锁定用户对应行，在事务内串行化需要按用户协调的写操作。
   *
   * @param user 当前用户或记录所属用户的 ID
   */
  public void lockOwner(String user) { // 锁定用户对应行，在事务内串行化需要按用户协调的写操作。
    if (users.lockById(user) == null) throw ApiException.missing();
  }

  /**
   * 仅供后台调度和匿名排名跨用户扫描；普通用户查询必须使用 get/list。
   * 扫描指定白名单聚合表，供后台定时任务执行跨用户检查。
   *
   * @param table 白名单业务表名
   * @param ownerField 保存资源归属信息的字段名
   * @param payloadField 保存业务 JSON 的字段名
   * @return 按方法条件整理的结果集合，元素及索引类型见方法签名
   */
  public List<ObjectNode> scan(String table, String ownerField, String payloadField) { // 仅供后台调度和匿名排名跨用户扫描。
    return mapper.scan(new AggregateTable(table)).stream()
        .map(row -> obj(ownerField, row.ownerId(), payloadField, parse(row.payload())))
        .toList();
  }

  /**
   * 取得待执行后台任务，供轮询执行器调度处理。
   *
   * @return 按方法条件整理的结果集合，元素及索引类型见方法签名
   */
  public List<ObjectNode> queuedJobs() { // 取得待执行后台任务，供轮询执行器调度处理。
    return mapper.findQueuedJobs().stream()
        .map(row -> obj("owner", row.ownerId(), "job", parse(row.payload())))
        .toList();
  }

  /**
   * 取得用户标识集合，供需要逐用户执行的后台处理使用。
   *
   * @return 按方法条件整理的结果集合，元素及索引类型见方法签名
   */
  public List<String> userIds() { // 取得用户标识集合，供需要逐用户执行的后台处理使用。
    return users.findAllIds();
  }

  /**
   * 生成请求或业务负载的稳定摘要，用于幂等及数据一致性判断。
   *
   * @param n 待规范化的 JSON 节点
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   */
  public String fingerprint(JsonNode n) { // 生成请求或业务负载的稳定摘要，用于幂等及数据一致性判断。
    try {
      return HexFormat.of()
          .formatHex(
              java.security.MessageDigest.getInstance("SHA-256")
                  .digest(n.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }
}
