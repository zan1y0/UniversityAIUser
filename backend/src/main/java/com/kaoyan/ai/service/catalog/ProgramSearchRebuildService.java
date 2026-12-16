package com.kaoyan.ai.service.catalog;

/**
 * ProgramSearchRebuildService 的业务服务契约，实现位于 impl 包。
 */
public interface ProgramSearchRebuildService {

  void recoverStaleMaintenance();

  RebuildResult rebuild();

  public record RebuildResult(String index, long indexed, long total, long durationMs) {}
}
