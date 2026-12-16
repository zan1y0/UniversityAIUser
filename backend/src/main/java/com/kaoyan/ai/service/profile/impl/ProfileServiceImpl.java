/**
 * 文件说明：个人学习资料业务服务，按当前用户读取及更新资料，维护版本并限制跨用户访问。
 */
package com.kaoyan.ai.service.profile.impl;

import com.kaoyan.ai.service.profile.ProfileService;

import static com.kaoyan.ai.common.util.Jsons.*;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.kaoyan.ai.repository.record.RecordRepository;
import com.kaoyan.ai.service.dispatch.DomainContext;
import org.springframework.stereotype.Service;

/**
 * 个人学习资料业务服务，按当前用户读取及更新资料，维护版本并限制跨用户访问。
 * <p>调用方式：由接口执行器、Controller 或其他业务组件调用；带权限、事务和调度注解的方法以对应注解为执行边界。</p>
 * <p>主要协作依赖：{@code RecordRepository db}。</p>
 */
@Service("profileService")
public class ProfileServiceImpl implements ProfileService {
  private final RecordRepository db;

  /**
   * 创建ProfileService实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
   *
   * @param db 业务持久化访问组件
   */
  public ProfileServiceImpl(RecordRepository db) { // 初始化ProfileService，保存依赖或初始数据。
    this.db = db;
  }

  /**
   * 读取当前用户学习资料，不存在时按业务规则准备或拒绝对应资源。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  public ObjectNode get(String user) { // 读取当前用户学习资料，不存在时按业务规则准备或拒绝对应资源。
    return db.get("profiles", user, user);
  }

  /**
   * 校验用户资料变更并按版本保存，保持资料归属和并发更新约束。
   *
   * @param c 领域请求上下文，包含用户及请求参数
   * @return 本方法生成或读取的业务数据，接口字段以对应 OpenAPI 契约为准
   */
  public ObjectNode update(DomainContext c) { // 校验用户资料变更并按版本保存，保持资料归属和并发更新约束。
    ObjectNode p = get(c.user());
    version(p, c.integer("version"));
    if (!c.body().path("targetProgramId").isNull())
      db.publicGet("programs", c.b("targetProgramId"));
    for (JsonNode b : c.body().path("baseline")) {
      require(b.path("score").asDouble() <= b.path("maxScore").asDouble(), "基础分数不得超过满分");
    }
    int old = p.path("version").asInt();
    c.body().fields().forEachRemaining(e -> p.set(e.getKey(), e.getValue()));
    p.put("version", old + 1);
    db.update("profiles", c.user(), c.user(), p, old);
    return p;
  }
}
