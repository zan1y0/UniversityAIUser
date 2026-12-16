/**
 * 文件说明：MQ 恢复状态机，记录连接代数与就绪状态，保证每次“断线 → 恢复”只通知一次。
 */
package com.kaoyan.ai.infrastructure.messaging.rabbit;

/**
 * MQ 恢复状态机（纯内存、线程安全）。
 *
 * <p>它把两个容易混淆的概念分开：
 *
 * <ul>
 *   <li>代数（epoch）：每检测到一次连接中断就加一，用来识别“断线之前发起、断线之后才返回”的陈旧探测。
 *   <li>就绪（ready）：只有消费者队列与绑定都恢复、确实能收到广播，才置为就绪。
 * </ul>
 *
 * <p>{@link #markReady(long)} 只在“未就绪 → 就绪”的那一次返回 true，调用方据此只广播一次恢复同步；
 * 重复的就绪回调（连接工厂、监听容器都会回调）返回 false，避免同步信号风暴。
 *
 * MQ 恢复状态机，记录连接代数与就绪状态，保证每次“断线 → 恢复”只通知一次。
 */
final class MqRecoveryState {

  private long epoch;
  private boolean ready;

  /** 当前是否已经就绪。 */
  synchronized boolean ready() { // 当前是否已经就绪。
    return ready;
  }

  /** 当前连接代数：每中断一次加一。 */
  synchronized long epoch() { // 当前连接代数：每中断一次加一。
    return epoch;
  }

  /**
   * 记录一次连接中断。
   *
   * @return 中断后的新代数，恢复探测需要携带它回来
   */
  synchronized long connectionLost() { // 记录一次连接中断。
    ready = false;
    return ++epoch;
  }

  /**
   * 用某次探测观察到的代数尝试标记就绪。
   *
   * @param observedEpoch 探测开始时读取的代数
   * @return true 表示状态刚刚从未就绪变为就绪，应当广播一次恢复同步；重复或陈旧回调返回 false
   */
  synchronized boolean markReady(long observedEpoch) { // 用某次探测观察到的代数尝试标记就绪。
    if (ready || observedEpoch != epoch) return false;
    ready = true;
    return true;
  }
}
