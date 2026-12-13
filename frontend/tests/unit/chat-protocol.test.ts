import { describe, expect, it } from 'vitest';
import { parseInbound } from '../../src/realtime/protocol';
import samples from './fixtures/chat-frames.json';

/**
 * 真实协议样例测试：样例与后端 `ChatRealtimeGateway` 实际发出的 JSON 结构一致
 * （后端 `ChatSocketIntegrationTests.protocolSamplesMatchGatewayPayload` 断言同一份样例）。
 * 这里必须做运行时校验，不能用类型断言替代解析。
 */
describe('站内消息 WebSocket 协议样例', () => {
  it('消息正文帧：{type:"message",message,person} 能被解析且不丢字段', () => {
    const frame = parseInbound(samples.message);
    expect(frame?.kind).toBe('message');
    if (frame?.kind !== 'message') throw new Error('unreachable');
    expect(frame.message.id).toBe(41);
    expect(frame.message.senderId).toBe('u-sender');
    expect(frame.message.recipientId).toBe('u-receiver');
    expect(frame.message.content).toBe('收到请回复');
    expect(frame.person?.displayName).toBe('林同学');
  });

  it('发送方（含第二设备）收到的正文帧携带接收者资料，也能被解析', () => {
    const frame = parseInbound(samples['message-sender-view']);
    expect(frame?.kind).toBe('message');
    if (frame?.kind !== 'message') throw new Error('unreachable');
    // person 是“接收方视角的对方资料”：发送方看到的是接收者。
    expect(frame.person?.id).toBe('u-receiver');
    expect(frame.person?.displayName).toBe('陈同学');
  });

  it('person 既不是发送者也不是接收者时整帧丢弃，避免把陌生资料写进会话', () => {
    expect(parseInbound(samples['message-bad-person'])).toBeNull();
  });

  it('成功 ACK 帧：{type:"ack",clientId,messageId,message}', () => {
    const frame = parseInbound(samples.ack);
    expect(frame?.kind).toBe('ack');
    if (frame?.kind !== 'ack') throw new Error('unreachable');
    expect(frame.ack.clientId).toBe('client-1');
    expect(frame.ack.message?.id).toBe(41);
  });

  it('失败确认帧：{type:"nak",clientId,code,message,retryable}', () => {
    const frame = parseInbound(samples.nak);
    expect(frame?.kind).toBe('nak');
    if (frame?.kind !== 'nak') throw new Error('unreachable');
    expect(frame.nak.code).toBe('NOT_FRIENDS');
    expect(frame.nak.retryable).toBe(false);
    expect(frame.nak.message).toContain('好友');
  });

  it('已读帧带 readerId，可区分本人多设备同步与对方回执', () => {
    const frame = parseInbound(samples.read);
    expect(frame?.kind).toBe('event');
    if (frame?.kind !== 'event' || frame.event.type !== 'read') throw new Error('unreachable');
    expect(frame.event.readerId).toBe('u-receiver');
    expect(frame.event.lastReadId).toBe(41);
  });

  it('旧的 {type:"ack", error:{...}} 结构被拒绝，不会当成成功 ACK', () => {
    const legacy = { type: 'ack', clientId: 'client-1', error: { code: 'NOT_FRIENDS', message: 'x' } };
    expect(parseInbound(legacy)).toBeNull();
  });

  it('缺少正文消息体的 message 帧被拒绝（旧客户端假设的裸 ChatMessage 也不再通过）', () => {
    expect(parseInbound(samples.bare)).toBeNull();
    expect(parseInbound({ type: 'message', message: { id: 'text' } })).toBeNull();
  });

  it('未知事件与非法 online 状态返回 null', () => {
    expect(parseInbound({ type: 'wat' })).toBeNull();
    expect(parseInbound({ type: 'presence', userId: 'u1', online: 'yes' })).toBeNull();
  });
});
