/**
 * 文件说明：文件存储后端抽象，统一二进制写入、读取、存在性判断、删除和移动语义，屏蔽本地磁盘与后续对象存储的差异。
 */
package com.kaoyan.ai.infrastructure.storage;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;

/**
 * 文件存储后端抽象，统一二进制写入、读取、存在性判断、删除和移动语义。
 * <p>职责边界：只负责按存储键搬运字节，不校验业务用途、所有权和 MIME；这些判断留在调用方。</p>
 * <p>存储键约定：由业务层生成的相对路径，例如文件 UUID 或 {@code attachments/ab/<sha256>}；实现方必须拒绝路径穿越。</p>
 */
public interface StorageBackend {

  /**
   * 返回当前实现名称，供日志和健康检查区分本地磁盘与对象存储。
   *
   * @return 存储方案标识，例如 {@code local}
   */
  String scheme(); // 返回当前实现名称，供日志和健康检查区分本地磁盘与对象存储。

  /**
   * 写入完整字节内容；键已存在时覆盖，写入过程对其他读者不可见。
   *
   * @param key 存储键，相对根目录的路径
   * @param bytes 待写入的字节内容
   * @throws IOException 当写入、落盘或原子替换失败时抛出
   */
  void put(String key, byte[] bytes) throws IOException; // 写入完整字节内容。

  /**
   * 从输入流写入内容；调用方负责关闭输入流，本方法读到流结束为止。
   *
   * @param key 存储键，相对根目录的路径
   * @param input 待写入的字节流
   * @throws IOException 当读取输入流或写入磁盘失败时抛出
   */
  void put(String key, InputStream input) throws IOException; // 从输入流写入内容。

  /**
   * 打开读取流；调用方必须关闭返回的流。
   *
   * @param key 存储键，相对根目录的路径
   * @return 指向该键内容的输入流
   * @throws IOException 当键不存在或读取失败时抛出
   */
  InputStream open(String key) throws IOException; // 打开读取流。

  /**
   * 判断存储键是否存在。
   *
   * @param key 存储键，相对根目录的路径
   * @return 存在返回 true，键不合法或不存在返回 false
   */
  boolean exists(String key); // 判断存储键是否存在。

  /**
   * 读取存储对象字节数，供进度计算和完整性校验使用。
   *
   * @param key 存储键，相对根目录的路径
   * @return 字节数
   * @throws IOException 当键不存在或读取元数据失败时抛出
   */
  long size(String key) throws IOException; // 读取存储对象字节数。

  /**
   * 删除存储键；键不存在时视为成功，便于重复清理。
   *
   * @param key 存储键，相对根目录的路径
   * @throws IOException 当删除失败时抛出
   */
  void delete(String key) throws IOException; // 删除存储键。

  /**
   * 移动存储对象，用于分片临时文件转正和重命名。
   *
   * @param fromKey 源存储键
   * @param toKey 目标存储键
   * @throws IOException 当源不存在或移动失败时抛出
   */
  void move(String fromKey, String toKey) throws IOException; // 移动存储对象。

  /**
   * 返回本地绝对路径，供 Nginx 内部跳转和 sendfile 使用；非本地实现返回 null。
   *
   * @param key 存储键，相对根目录的路径
   * @return 本地绝对路径；非本地实现返回 null
   */
  Path localPath(String key); // 返回本地绝对路径，供 Nginx 内部跳转使用。
}