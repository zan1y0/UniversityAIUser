package com.kaoyan.ai.infrastructure.search;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.kaoyan.ai.common.exception.ApiException;
import com.kaoyan.ai.common.util.Jsons;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.Instant;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** 游标绑定当前用户与查询，防篡改；配置共享密钥可支持多实例，未配置时重启将使旧游标失效。 */
@Component
public class SearchCursorCodec {
  private final byte[] key;
  public SearchCursorCodec(@Value("${app.global-search.cursor-secret:}") String secret) {
    if (secret.isBlank()) { key = new byte[32]; new SecureRandom().nextBytes(key); }
    else {
      if (secret.getBytes(StandardCharsets.UTF_8).length < 32) throw new IllegalArgumentException("搜索游标密钥至少 32 字节");
      key = secret.getBytes(StandardCharsets.UTF_8);
    }
  }
  public String encode(String pit, JsonNode sort, String scope, long seen) {
    var payload = Jsons.obj("pit", pit, "sort", sort, "scope", scope, "seen", seen,
        "expires", Instant.now().plusSeconds(120).getEpochSecond());
    String value = Base64.getUrlEncoder().withoutPadding().encodeToString(payload.toString().getBytes(StandardCharsets.UTF_8));
    return value + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(sign(value));
  }
  public ObjectNode decode(String cursor, String scope) {
    try {
      if (cursor.length() > 32768) throw new IllegalArgumentException();
      String[] parts = cursor.split("\\.");
      if (parts.length != 2 || !MessageDigest.isEqual(sign(parts[0]), Base64.getUrlDecoder().decode(parts[1]))) throw new IllegalArgumentException();
      var data = (ObjectNode) Jsons.parse(new String(Base64.getUrlDecoder().decode(parts[0]), StandardCharsets.UTF_8));
      if (!scope.equals(data.path("scope").asText()) || data.path("expires").asLong() <= Instant.now().getEpochSecond()
          || !data.path("sort").isArray() || data.path("sort").isEmpty() || data.path("pit").asText().isBlank()
          || !data.path("seen").isIntegralNumber() || data.path("seen").asLong() < 0) throw new IllegalArgumentException();
      return data;
    } catch (RuntimeException error) { throw new ApiException(400, "INVALID_CURSOR", "搜索游标无效、过期或不属于当前查询，请重新搜索"); }
  }
  public static String scope(String value) {
    try { return java.util.HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8))); }
    catch (GeneralSecurityException error) { throw new IllegalStateException(error); }
  }
  private byte[] sign(String value) {
    try {
      var mac = Mac.getInstance("HmacSHA256"); mac.init(new SecretKeySpec(key, "HmacSHA256"));
      return mac.doFinal(value.getBytes(StandardCharsets.UTF_8));
    } catch (GeneralSecurityException error) { throw new IllegalStateException(error); }
  }
}
