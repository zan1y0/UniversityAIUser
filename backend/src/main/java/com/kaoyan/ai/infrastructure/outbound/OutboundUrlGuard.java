/**
 * 文件说明：出站地址安全策略，防止服务端请求伪造（SSRF）把请求引向内网、回环或云元数据地址。
 */
package com.kaoyan.ai.infrastructure.outbound;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 出站地址校验工具：在发起外部 HTTP 调用前检查协议、主机与解析后的 IP 段。
 * <p>默认允许内网地址（本地开发需要访问 127.0.0.1 上的模型与搜索服务）；
 * 生产环境设置 {@code APP_OUTBOUND_ALLOW_PRIVATE=false} 后，回环、私有、链路本地、组播和云元数据地址一律拒绝；
 * {@code APP_OUTBOUND_ALLOWED_HOSTS} 可配置逗号分隔的主机白名单，配置后只允许白名单主机。</p>
 */
public final class OutboundUrlGuard {
  private static final Logger log = LoggerFactory.getLogger(OutboundUrlGuard.class);
  /** 是否允许访问私有/回环地址，默认 true 以兼容本地开发。 */
  private static final boolean ALLOW_PRIVATE = !"false".equalsIgnoreCase(read("APP_OUTBOUND_ALLOW_PRIVATE", "true"));
  /** 主机白名单；为空表示不限制主机名。 */
  private static final List<String> ALLOWED_HOSTS = parseHosts(read("APP_OUTBOUND_ALLOWED_HOSTS", ""));

  private OutboundUrlGuard() {
    // 工具类禁止实例化。
  }

  /**
   * 校验待访问的外部地址。
   *
   * @param uri 外部服务地址
   * @throws IllegalArgumentException 协议不合法或目标地址被安全策略拒绝时抛出
   */
  public static void verify(URI uri) {
    if (uri == null) throw new IllegalArgumentException("外部服务地址不能为空");
    String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
    if (!scheme.equals("http") && !scheme.equals("https")) {
      throw new IllegalArgumentException("外部服务地址必须使用 HTTP 或 HTTPS：" + uri);
    }
    if (uri.getUserInfo() != null) throw new IllegalArgumentException("外部服务地址不允许携带用户信息：" + uri);
    String host = uri.getHost();
    if (host == null || host.isBlank()) throw new IllegalArgumentException("外部服务地址缺少主机名：" + uri);
    String normalized = host.toLowerCase(Locale.ROOT);
    if (!ALLOWED_HOSTS.isEmpty() && ALLOWED_HOSTS.stream().noneMatch(normalized::equals)) {
      throw new IllegalArgumentException("主机不在出站白名单内：" + host);
    }
    if (ALLOW_PRIVATE) return;
    if (normalized.equals("localhost") || normalized.endsWith(".localhost") || normalized.equals("metadata.google.internal")) {
      throw new IllegalArgumentException("出站地址被拒绝（本地或云元数据主机）：" + host);
    }
    try {
      for (InetAddress address : InetAddress.getAllByName(host)) {
        if (isBlocked(address)) {
          throw new IllegalArgumentException("出站地址被拒绝（内网或特殊用途地址）：" + host);
        }
      }
    } catch (UnknownHostException e) {
      throw new IllegalArgumentException("出站地址无法解析：" + host, e);
    }
  }

  private static boolean isBlocked(InetAddress address) {
    if (address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isLinkLocalAddress()
        || address.isSiteLocalAddress() || address.isMulticastAddress()) return true;
    byte[] bytes = address.getAddress();
    // 云元数据与 IPv6 唯一本地地址：169.254.0.0/16、fc00::/7。
    if (bytes.length == 4 && (bytes[0] & 0xFF) == 169 && (bytes[1] & 0xFF) == 254) return true;
    return bytes.length == 16 && (bytes[0] & 0xFE) == 0xFC;
  }

  private static List<String> parseHosts(String raw) {
    if (raw == null || raw.isBlank()) return List.of();
    List<String> hosts = new ArrayList<>();
    Arrays.stream(raw.split(",")).map(String::trim).filter(s -> !s.isEmpty())
        .map(s -> s.toLowerCase(Locale.ROOT)).forEach(hosts::add);
    return List.copyOf(hosts);
  }

  private static String read(String key, String fallback) {
    String value = System.getProperty(key);
    if (value == null || value.isBlank()) value = System.getenv(key);
    return value == null || value.isBlank() ? fallback : value.trim();
  }
}