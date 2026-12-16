/**
 * 文件说明：MQ 恢复状态机单元测试，覆盖启动、断线、恢复、重复回调与陈旧回调的竞态。
 */
package com.kaoyan.ai.infrastructure.messaging.rabbit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * 恢复状态机只做三件事：记录当前是否就绪、记录连接代数（epoch）、判定某次回调是否应触发一次恢复同步。
 *
 * <p>要求：每次“断线 → 恢复”只通知一次；重复的就绪回调（例如监听容器与连接工厂各回调一次）
 * 不得重复通知；断线之前发起、断线之后才返回的就绪检查属于陈旧结果，不能把状态改回就绪。
 */
class MqRecoveryStateTests {

  @Test
  void initialReadinessNotifiesExactlyOnce() { // 验证首次就绪仅触发一次通知。
    MqRecoveryState state = new MqRecoveryState();
    assertFalse(state.ready(), "初始状态应为未就绪，等待首次探测");
    assertEquals(0L, state.epoch());

    assertTrue(state.markReady(0), "首次就绪需要通知一次，用于启动补齐");
    assertTrue(state.ready());
    assertFalse(state.markReady(0), "重复的就绪回调不得重复通知");
  }

  @Test
  void reconnectionAfterLossNotifiesAgainOnce() { // 验证断线重连后仅再次通知一次。
    MqRecoveryState state = new MqRecoveryState();
    assertTrue(state.markReady(0));

    long epoch = state.connectionLost();
    assertEquals(1L, epoch);
    assertFalse(state.ready());

    assertTrue(state.markReady(1), "恢复后需要再通知一次");
    assertFalse(state.markReady(1));
  }

  @Test
  void staleReadinessCheckFromBeforeLossIsIgnored() { // 验证忽略断线前遗留的就绪检查结果。
    MqRecoveryState state = new MqRecoveryState();
    assertTrue(state.markReady(0));

    // 假设探测在断线前开始，断线后才返回：观测到的代数已经过期，不能据此恢复。
    long observed = state.epoch();
    state.connectionLost();

    assertFalse(state.markReady(observed), "陈旧探测不得把状态改成就绪");
    assertFalse(state.ready());
    assertTrue(state.markReady(state.epoch()), "同一代数的新探测才可以恢复");
  }

  @Test
  void consecutiveOutagesEachNotifyOnce() { // 验证连续多次故障恢复各通知一次。
    MqRecoveryState state = new MqRecoveryState();
    assertTrue(state.markReady(0));
    for (int round = 1; round <= 2; round++) {
      state.connectionLost();
      state.connectionLost(); // 同一轮重复的断线回调只应推进一次语义（代数可再增，但只恢复一次）
      assertTrue(state.markReady(state.epoch()), "第 " + round + " 轮恢复需要通知");
      assertFalse(state.markReady(state.epoch()), "第 " + round + " 轮重复回调不得再通知");
    }
  }

  @Test
  void readinessSummaryIsStableWhenRepeatedlyChecked() { // 验证重复就绪检查返回稳定结果。
    MqRecoveryState state = new MqRecoveryState();
    for (int i = 0; i < 5; i++) assertFalse(state.ready());
    assertTrue(state.markReady(state.epoch()));
    for (int i = 0; i < 5; i++) assertFalse(state.markReady(state.epoch()));
  }
}
