/**
 * 文件说明：实时通道内部信号，只在应用内传播，不进入消息持久化表。
 */
package com.kaoyan.ai.infrastructure.realtime;

/**
 * 实时通道内部信号，只在应用内传播，不进入消息持久化表。
 */
public final class ChatSignals {
  // 步骤 1：工具类，不给外部 new。
  private ChatSignals() { // 限制工具类实例化。
  }

  /**
   * 某个用户的在线状态发生翻转（从无连接变为在线，或最后一个连接消失）。
   *
   * @param userId 用户 ID
   * @param online true 表示刚上线，false 表示刚离线
   */
  // 步骤 2：在线状态翻转事件：只在应用内传播，由实时网关转成好友队列里的 presence 帧。
  public record PresenceChanged(String userId, boolean online) {}
}
