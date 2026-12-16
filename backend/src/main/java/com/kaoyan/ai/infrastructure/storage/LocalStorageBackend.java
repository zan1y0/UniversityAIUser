/**
 * 文件说明：本地磁盘存储实现，按存储键写入私有文件目录，写入先落临时文件再原子转正，避免读到半截内容。
 */
package com.kaoyan.ai.infrastructure.storage;

import com.kaoyan.ai.common.exception.ApiException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.*;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * 本地磁盘存储实现，按存储键写入私有文件目录。
 * <p>一致性策略：先写入 {@code .tmp} 下的临时文件，再原子移动到目标键；中途异常不会留下可见的半截文件。</p>
 * <p>安全策略：存储键只允许字母数字与 {@code . _ - /}，每个路径段必须以字母数字开头，因此 {@code ..} 之类的穿越写法在格式校验阶段即被拒绝。</p>
 */
@Service
public class LocalStorageBackend implements StorageBackend {
  private static final Pattern KEY =
      Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,63}(/[A-Za-z0-9][A-Za-z0-9._-]{0,63}){0,3}");
  private static final String TEMP_DIRECTORY = ".tmp";
  private final Path root;
  private final Path temp;

  /**
   * 创建本地存储后端并确保根目录与临时目录存在。
   *
   * @param directory 文件存储根目录，来自 {@code app.files-directory}
   * @throws IOException 当目录无法创建时抛出，启动阶段即失败优于运行期才发现
   */
  public LocalStorageBackend(@Value("${app.files-directory}") String directory) throws IOException { // 初始化本地存储后端并准备目录。
    this.root = Path.of(directory).toAbsolutePath().normalize();
    this.temp = root.resolve(TEMP_DIRECTORY);
    Files.createDirectories(root);
    Files.createDirectories(temp);
  }

  @Override
  public String scheme() { // 返回存储方案标识。
    return "local";
  }

  /**
   * 校验存储键并解析为根目录下的绝对路径。
   *
   * @param key 存储键，相对根目录的路径
   * @return 归一化后的绝对路径
   */
  private Path resolve(String key) { // 校验存储键并解析为绝对路径。
    if (key == null || !KEY.matcher(key).matches()) throw ApiException.missing();
    Path path = root.resolve(key).normalize();
    if (!path.startsWith(root) || path.equals(root) || path.startsWith(temp)) throw ApiException.missing();
    return path;
  }

  /**
   * 把临时文件原子转正为目标键。
   *
   * @param source 已写完的临时文件
   * @param target 目标绝对路径
   * @throws IOException 当移动失败时抛出
   */
  private void promote(Path source, Path target) throws IOException { // 把临时文件原子转正为目标键。
    Files.createDirectories(target.getParent());
    try {
      Files.move(source, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    } catch (AtomicMoveNotSupportedException e) {
      Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
    }
  }

  @Override
  public void put(String key, byte[] bytes) throws IOException { // 写入完整字节内容。
    Path target = resolve(key);
    Path staging = temp.resolve(UUID.randomUUID() + ".part");
    try {
      Files.write(staging, bytes, StandardOpenOption.CREATE_NEW);
      promote(staging, target);
    } catch (IOException | RuntimeException e) {
      Files.deleteIfExists(staging);
      throw e;
    }
  }

  @Override
  public void put(String key, InputStream input) throws IOException { // 从输入流写入内容。
    Path target = resolve(key);
    Path staging = temp.resolve(UUID.randomUUID() + ".part");
    try {
      Files.copy(input, staging, StandardCopyOption.REPLACE_EXISTING);
      promote(staging, target);
    } catch (IOException | RuntimeException e) {
      Files.deleteIfExists(staging);
      throw e;
    }
  }

  @Override
  public InputStream open(String key) throws IOException { // 打开读取流。
    Path path = resolve(key);
    if (!Files.isRegularFile(path)) throw ApiException.missing();
    return Files.newInputStream(path, StandardOpenOption.READ);
  }

  @Override
  public boolean exists(String key) { // 判断存储键是否存在。
    try {
      return Files.isRegularFile(resolve(key));
    } catch (ApiException e) {
      return false;
    }
  }

  @Override
  public long size(String key) throws IOException { // 读取存储对象字节数。
    Path path = resolve(key);
    if (!Files.isRegularFile(path)) throw ApiException.missing();
    return Files.size(path);
  }

  @Override
  public void delete(String key) throws IOException { // 删除存储键。
    Files.deleteIfExists(resolve(key));
  }

  @Override
  public void move(String fromKey, String toKey) throws IOException { // 移动存储对象。
    Path source = resolve(fromKey);
    if (!Files.isRegularFile(source)) throw ApiException.missing();
    promote(source, resolve(toKey));
  }

  @Override
  public Path localPath(String key) { // 返回本地绝对路径，供 Nginx 内部跳转使用。
    return resolve(key);
  }
}