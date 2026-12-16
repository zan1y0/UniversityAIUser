/**
 * 文件说明：音频内容校验工具，使用 JDK 或配置的 ffprobe 检测真实音频时长，供上传校验使用。
 */
package com.kaoyan.ai.infrastructure.storage;

import static com.kaoyan.ai.common.util.Jsons.*;

import com.kaoyan.ai.common.exception.ApiException;
import java.io.*;
import java.nio.file.*;
import java.util.concurrent.TimeUnit;
import javax.sound.sampled.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * WAV 使用 JDK 解码；其他格式可通过本机配置的 ffprobe 校验真实时长。
 * 音频内容校验工具，使用 JDK 或配置的 ffprobe 检测真实音频时长，供上传校验使用。
 */
@Component
public class AudioInspector {
  private final String ffprobe;

  /**
   * 创建AudioInspector实例，接收并保存本流程所需的依赖或初始数据；构造阶段的校验按实现立即执行。
   *
   * @param ffprobe 用于检测非 WAV 音频的 ffprobe 程序路径
   */
  public AudioInspector(@Value("${app.ffprobe-executable:}") String ffprobe) { // 初始化AudioInspector，保存依赖或初始数据。
    this.ffprobe = ffprobe;
  }

  /**
   * 验证音频实际可解析性并取得秒数；WAV 使用 JDK，其他允许格式调用配置的 ffprobe。
   * <p>业务拒绝：VALIDATION_FAILED：音频解码失败；PROVIDER_TIMEOUT：音频检查超时；DEPENDENCY_UNAVAILABLE：音频检查已停止；DEPENDENCY_UNAVAILABLE：音频工具不可用或未提供可核实时长。</p>
   *
   * @param bytes 实际文件二进制内容
   * @param mime 识别或约定的媒体类型
   * @return 可解析音频的真实时长，单位秒
   */
  public double duration(byte[] bytes, String mime) { // 验证音频实际可解析性并取得秒数。
    if (mime.equals("audio/wav")) {
      try (AudioInputStream in = AudioSystem.getAudioInputStream(new ByteArrayInputStream(bytes))) {
        double seconds = (double) in.getFrameLength() / in.getFormat().getFrameRate();
        require(Double.isFinite(seconds) && seconds > 0 && seconds <= 600, "音频时长须为0至600秒");
        return seconds;
      } catch (IOException | UnsupportedAudioFileException e) {
        throw new ApiException(422, "VALIDATION_FAILED", "音频解码失败");
      }
    }
    if (ffprobe.isBlank())
      throw new ApiException(
          503,
          "DEPENDENCY_UNAVAILABLE",
          "请配置 APP_FFPROBE_EXECUTABLE 以校验 MP3、WebM 和 OGG 时长，或使用 WAV 音频");
    Path file = null;
    Process process = null;
    try {
      file = Files.createTempFile("study-audio-", ".bin");
      Files.write(file, bytes);
      process =
          new ProcessBuilder(
                  ffprobe,
                  "-v",
                  "error",
                  "-show_entries",
                  "format=duration",
                  "-of",
                  "json",
                  file.toString())
              .redirectErrorStream(true)
              .start();
      if (!process.waitFor(10, TimeUnit.SECONDS)) {
        process.destroyForcibly();
        throw new ApiException(504, "PROVIDER_TIMEOUT", "音频检查超时");
      }
      byte[] output = process.getInputStream().readNBytes(4096);
      require(process.exitValue() == 0, "音频格式无法解码");
      String value =
          parse(new String(output, java.nio.charset.StandardCharsets.UTF_8))
              .path("format")
              .path("duration")
              .asText();
      double seconds = Double.parseDouble(value);
      require(Double.isFinite(seconds) && seconds > 0 && seconds <= 600, "音频时长无法核实或超过600秒");
      return seconds;
    } catch (ApiException e) {
      throw e;
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new ApiException(503, "DEPENDENCY_UNAVAILABLE", "音频检查已停止");
    } catch (Exception e) {
      throw new ApiException(503, "DEPENDENCY_UNAVAILABLE", "音频工具不可用或未提供可核实时长");
    } finally {
      if (process != null && process.isAlive()) process.destroyForcibly();
      if (file != null)
        try {
          Files.deleteIfExists(file);
        } catch (IOException ignored) {
        }
    }
  }
}
