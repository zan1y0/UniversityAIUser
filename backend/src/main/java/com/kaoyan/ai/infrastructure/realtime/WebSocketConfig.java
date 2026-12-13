/**
 * 文件说明：站内消息的 WebSocket + STOMP 配置。
 */
package com.kaoyan.ai.infrastructure.realtime;

import java.util.Arrays;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketTransportRegistration;

/**
 * 站内消息的 WebSocket + STOMP 配置。
 * <p>端点沿用现有 Cookie Path：{@code /api/v1/ws}，这样 HttpOnly 的 AUTH_TOKEN 与 CSRF 会话在握手中自然可用，
 * 前端无需读取令牌，也不会把令牌放进 URL。Origin 复用 {@code app.cors.allowed-origins} 白名单。</p>
 * <p>当前是单实例部署，因此使用 Simple Broker（内存）；Redis 在线状态只表示“谁在线”，不代表跨实例消息路由。
 * 多实例部署时需要叠加消息广播与本地投递，见交付说明。</p>
 */
@Configuration
@EnableWebSocketMessageBroker
public class WebSocketConfig implements WebSocketMessageBrokerConfigurer {

  private final ChatHandshakeInterceptor handshake;
  private final ChatInboundInterceptor inbound;
  private final ChatSessions sessions;
  private final String origins;
  private final long heartbeatMs;

  /**
   * @param handshake 握手认证拦截器
   * @param inbound STOMP 入站拦截器
   * @param sessions 连接注册表
   * @param origins 允许的来源白名单，逗号分隔
   * @param heartbeatMs 服务端与客户端之间的心跳周期
   */
  public WebSocketConfig(ChatHandshakeInterceptor handshake, ChatInboundInterceptor inbound,
      ChatSessions sessions, @Value("${app.cors.allowed-origins}") String origins,
      @Value("${app.realtime.heartbeat-ms:10000}") long heartbeatMs) { // 初始化WebSocketConfig，保存依赖或初始数据。
    this.handshake = handshake;
    this.inbound = inbound;
    this.sessions = sessions;
    this.origins = origins;
    this.heartbeatMs = heartbeatMs;
  }

  @Override
  public void registerStompEndpoints(StompEndpointRegistry registry) { // 注册 WebSocket 连接端点、来源白名单和握手认证拦截器。
    var endpoint = registry.addEndpoint("/api/v1/ws");
    String[] allowed = Arrays.stream(origins.split(",")).map(String::trim).filter(s -> !s.isEmpty())
        .toArray(String[]::new);
    if (allowed.length > 0) endpoint.setAllowedOrigins(allowed);
    endpoint.addInterceptors(handshake);
  }

  @Override
  public void configureMessageBroker(MessageBrokerRegistry registry) { // 配置内存消息代理、心跳及应用和用户目的地前缀。
    registry.enableSimpleBroker("/queue")
        .setHeartbeatValue(new long[] {heartbeatMs, heartbeatMs})
        .setTaskScheduler(chatBrokerScheduler());
    registry.setApplicationDestinationPrefixes("/app");
    registry.setUserDestinationPrefix("/user");
  }

  @Override
  public void configureClientInboundChannel(ChannelRegistration registration) { // 配置 STOMP 入站认证拦截器和处理线程池。
    registration.interceptors(inbound);
    registration.taskExecutor().corePoolSize(2).maxPoolSize(16).queueCapacity(2000);
  }

  @Override
  public void configureWebSocketTransport(WebSocketTransportRegistration registration) { // 设置消息大小、发送缓冲及超时限制，并跟踪底层连接。
    registration.setMessageSizeLimit(64 * 1024)
        .setSendBufferSizeLimit(512 * 1024)
        .setSendTimeLimit(20_000)
        .addDecoratorFactory(handler -> new ChatSocketTracker(handler, sessions));
  }

  /**
   * 供 Broker 心跳使用的调度器；与 @Scheduled 的调度器分开，避免影响既有定时任务。
   *
   * @return 专用调度器
   */
  @Bean(name = "chatBrokerScheduler")
  public ThreadPoolTaskScheduler chatBrokerScheduler() { // 供 Broker 心跳使用的调度器。
    var scheduler = new ThreadPoolTaskScheduler();
    scheduler.setPoolSize(2);
    scheduler.setThreadNamePrefix("chat-broker-");
    scheduler.setDaemon(true);
    scheduler.initialize();
    return scheduler;
  }
}
