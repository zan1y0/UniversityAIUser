/**
 * 文件说明：传输层装饰器：记录底层 WebSocket 会话，并在连接关闭时清理注册表。
 */
package com.kaoyan.ai.infrastructure.realtime;

import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.WebSocketHandlerDecorator;

/**
 * 传输层装饰器：记录底层 WebSocket 会话，并在连接关闭时清理注册表。
 * <p>STOMP 的 CONNECT/DISCONNECT 帧可能缺失（网络中断、浏览器崩溃），因此真正的清理放在这里；
 * 服务端主动断开（令牌过期、权限变化）也需要拿到 WebSocketSession 才能执行。</p>
 */
public class ChatSocketTracker extends WebSocketHandlerDecorator {
  private final ChatSessions sessions;

  /**
   * @param delegate 实际处理 STOMP 帧的处理器
   * @param sessions 连接注册表
   */
  public ChatSocketTracker(WebSocketHandler delegate, ChatSessions sessions) { // 初始化ChatSocketTracker，保存依赖或初始数据。
    super(delegate);
    this.sessions = sessions;
  }

  @Override
  public void afterConnectionEstablished(WebSocketSession session) throws Exception { // 在 WebSocket 连接建立后登记底层会话。
    super.afterConnectionEstablished(session);
    sessions.socket(session.getId(), session);
  }

  @Override
  public void afterConnectionClosed(WebSocketSession session, CloseStatus status) throws Exception { // 在 WebSocket 连接关闭后清理会话记录。
    try {
      sessions.detach(session.getId());
    } finally {
      super.afterConnectionClosed(session, status);
    }
  }

  @Override
  public void handleTransportError(WebSocketSession session, Throwable exception) throws Exception { // 在连接传输失败时清理会话并处理异常。
    sessions.detach(session.getId());
    super.handleTransportError(session, exception);
  }
}
