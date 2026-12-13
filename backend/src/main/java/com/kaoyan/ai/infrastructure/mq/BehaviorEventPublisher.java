/**
 * 文件说明：行为事件发布接口，接入层只依赖该接口，由配置决定写入消息队列还是直接落库。
 */
package com.kaoyan.ai.infrastructure.mq;

import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;

/**
 * 行为事件发布器：把已校验的事件投递到下游。
 * <p>默认实现直接写库，保证未部署 Kafka 时链路仍可运行。</p>
 */
public interface BehaviorEventPublisher {
  /**
   * 发布一批事件。
   *
   * @param user 事件归属用户
   * @param events 事件负载
   */
  void publish(String user, List<ObjectNode> events); // 发布一批事件。

  /**
   * 返回当前投递目标标识，用于接口回执。
   *
   * @return 目标标识
   */
  String topic(); // 返回当前投递目标标识，用于接口回执。
}
