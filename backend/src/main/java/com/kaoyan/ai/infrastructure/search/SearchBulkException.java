/**
 * 文件说明：批量写入部分失败异常，携带失败条数与首个失败原因，避免重建误报成功。
 */
package com.kaoyan.ai.infrastructure.search;

/** Bulk 响应中出现失败项。 */
public class SearchBulkException extends RuntimeException {
  private final int failed;
  private final int total;

  public SearchBulkException(int failed, int total, String message) {
    super("Bulk 写入失败 " + failed + "/" + total + " 条：" + message);
    this.failed = failed;
    this.total = total;
  }

  public int failed() {
    return failed;
  }

  public int total() {
    return total;
  }
}
