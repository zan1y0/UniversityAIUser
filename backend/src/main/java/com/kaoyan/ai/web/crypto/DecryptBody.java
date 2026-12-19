/**
 * 文件说明：请求体解密注解，标记在 JsonNode 参数上启用可选传输加密解析。
 */
package com.kaoyan.ai.web.crypto;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 标记控制器 JsonNode 参数：请求头带 {@code X-Crypto: AES-256-GCM} 时先解密信封再按明文 JSON 解析。
 * <p>该注解只改变参数解析方式，不改变接口契约；明文请求在未开启强制加密时仍然可用。</p>
 */
@Documented
@Target(ElementType.PARAMETER)
@Retention(RetentionPolicy.RUNTIME)
public @interface DecryptBody {}