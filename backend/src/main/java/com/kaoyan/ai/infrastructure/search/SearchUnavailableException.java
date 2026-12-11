/**
 * 文件说明：全文搜索依赖不可用异常，连接、认证、超时或索引未就绪时抛出。
 */
package com.kaoyan.ai.infrastructure.search;

/** Elasticsearch 不可用或索引尚未就绪。 */
public class SearchUnavailableException extends RuntimeException {
  public SearchUnavailableException(String message) {
    super(message);
  }

  public SearchUnavailableException(String message, Throwable cause) {
    super(message, cause);
  }
}
