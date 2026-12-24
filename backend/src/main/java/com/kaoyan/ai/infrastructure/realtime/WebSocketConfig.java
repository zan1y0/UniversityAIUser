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
 * 端点/心跳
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
  // 步骤 1：保存依赖，并读出两个配置：允许的来源白名单（app.cors.allowed-origins）和心跳周期（app.realtime.heartbeat-ms，默认 10 秒）。
  public WebSocketConfig(ChatHandshakeInterceptor handshake, ChatInboundInterceptor inbound,
      ChatSessions sessions, @Value("${app.cors.allowed-origins}") String origins,
      @Value("${app.realtime.heartbeat-ms:10000}") long heartbeatMs) { // 初始化WebSocketConfig，保存依赖或初始数据。
    this.handshake = handshake;
    this.inbound = inbound;
    this.sessions = sessions;
    this.origins = origins;
    this.heartbeatMs = heartbeatMs;
  }

  // 步骤 2：注册 STOMP 握手端点，并决定哪些来源可以连、由谁在升级前做鉴权。
  // 【答辩】实时聊天入口：注册端点 /api/v1/ws（在登录 Cookie 路径内），并挂握手认证拦截器。
  @Override
  public void registerStompEndpoints(StompEndpointRegistry registry) { // 注册 WebSocket 连接端点、来源白名单和握手认证拦截器。
    // 步骤 3：端点路径用 /api/v1/ws，正好落在登录 Cookie 的 Path 内；浏览器握手时会自动带上 HttpOnly 令牌，前端不用读令牌。
    var endpoint = registry.addEndpoint("/api/v1/ws");

    // 步骤 4：把逗号分隔的白名单拆成数组，去掉空格和空项；配置为空表示不额外限制来源。
    String[] allowed = Arrays.stream(origins.split(",")).map(String::trim).filter(s -> !s.isEmpty())
        .toArray(String[]::new);
    if (allowed.length > 0) endpoint.setAllowedOrigins(allowed);

    // 步骤 5：挂上握手拦截器，在协议升级前就完成鉴权；没通过的直接以 HTTP 状态码拒绝，不会建出“半认证”连接。
    endpoint.addInterceptors(handshake);
  }

  // 步骤 6：配置消息代理：能用哪些目的地前缀、心跳多久一次、业务消息发到哪里。
  // 【答辩】内存 Broker + 双向心跳：/app 是前端发送前缀，/user 是个人队列前缀，心跳默认 10 秒。
  @Override
  public void configureMessageBroker(MessageBrokerRegistry registry) { // 配置内存消息代理、心跳及应用和用户目的地前缀。
    // 步骤 7：用内存版 Broker，只开 /queue 目的地；心跳两个方向都用 heartbeatMs（默认 10 秒），任一端连续两个周期收不到对端心跳就判定连接已断。
    registry.enableSimpleBroker("/queue")
        .setHeartbeatValue(new long[] {heartbeatMs, heartbeatMs})
        .setTaskScheduler(chatBrokerScheduler());

    // 步骤 8：业务消息发到 /app/** 交给后端处理；/user/** 由框架按 Principal 换算成这个人的个人队列。
    registry.setApplicationDestinationPrefixes("/app");
    registry.setUserDestinationPrefix("/user");
  }

  // 步骤 9：给入站通道挂拦截器（逐帧校验），并配 2~16 个线程、2000 的排队上限，防止突发消息把线程打满。
  @Override
  public void configureClientInboundChannel(ChannelRegistration registration) { // 配置 STOMP 入站认证拦截器和处理线程池。
    registration.interceptors(inbound);
    registration.taskExecutor().corePoolSize(2).maxPoolSize(16).queueCapacity(2000);
  }

  // 步骤 10：限制单帧 64KB、发送缓冲 512KB、单次发送最长 20 秒；再挂连接跟踪器，服务端才拿得到底层连接、能主动断开。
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
  // 步骤 11：Broker 心跳专用调度器（第 7 步配置 Broker 时就会用到）；单独一个池，免得和业务定时任务互相拖慢。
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
