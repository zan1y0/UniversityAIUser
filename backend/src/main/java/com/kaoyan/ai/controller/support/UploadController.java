/**
 * 文件说明：分片上传接口入口，提供创建会话、接收分片、查询进度、合并完成与取消清理五个端点。
 */
package com.kaoyan.ai.controller.support;

import static com.kaoyan.ai.common.util.Jsons.obj;

import com.fasterxml.jackson.databind.JsonNode;
import com.kaoyan.ai.common.exception.ApiException;
import com.kaoyan.ai.infrastructure.storage.UploadSessionService;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/**
 * 分片上传接口入口，提供创建会话、接收分片、查询进度、合并完成与取消清理五个端点。
 * <p>职责边界：只做参数绑定、调用服务与响应封装；分片长度、摘要校验和合并逻辑都在 {@code UploadSessionService}。</p>
 * <p>接口范围：{@code POST /api/v1/files/uploads}；{@code PUT /api/v1/files/uploads/{uploadId}/parts/{index}}；
 * {@code GET /api/v1/files/uploads/{uploadId}}；{@code POST /api/v1/files/uploads/{uploadId}/complete}；
 * {@code DELETE /api/v1/files/uploads/{uploadId}}。</p>
 * <p>与统一执行器的差别：分片正体是 {@code application/octet-stream} 原始字节，不走 JSON 请求体校验；
 * 身份、CSRF 与角色权限仍由 Spring Security 的 {@code /api/v1/files/**} 规则约束。</p>
 */
@RestController
public class UploadController {
  private final UploadSessionService uploads;

  /**
   * 创建分片上传接口入口。
   *
   * @param uploads 分片上传会话服务
   */
  public UploadController(UploadSessionService uploads) { // 保存依赖。
    this.uploads = uploads;
  }

  /**
   * 创建上传会话，计算分片大小与分片数；给出 sha256 且命中已有文件时直接返回已完成会话。
   * <p>HTTP 接口：{@code POST /api/v1/files/uploads}；操作标识：{@code op908}。</p>
   * <p>契约说明：单文件上限 300MiB；fileName 最长 100 字符；chunkSize 会被夹到 1-8MiB；会话 24 小时后过期。</p>
   *
   * @param body 创建会话请求正文，模型 UploadSessionInput
   * @param request 当前 HTTP 请求
   * @return 201 与 UploadSession；参数不合法返回 422
   */
  @PostMapping("/api/v1/files/uploads")
  public ResponseEntity<?> op908(@RequestBody(required = false) JsonNode body, HttpServletRequest request) { // 创建上传会话。
    return reply(201, "上传会话已创建", uploads.create(body, request), request);
  }

  /**
   * 上传一个分片；重复上传同一序号会覆盖，便于失败重试与断点续传。
   * <p>HTTP 接口：{@code PUT /api/v1/files/uploads/{uploadId}/parts/{index}}；操作标识：{@code op909}。</p>
   * <p>请求正文：application/octet-stream 原始字节，长度必须等于会话约定的该片长度。</p>
   *
   * @param uploadId 上传会话标识
   * @param index 分片序号，从 0 开始
   * @param request 当前 HTTP 请求，正文字节直接写入存储
   * @return 200 与 UploadPartAck；分片长度不符返回 422
   * @throws IOException 当写入存储失败时抛出
   */
  @PutMapping("/api/v1/files/uploads/{uploadId}/parts/{index}")
  public ResponseEntity<?> op909(
      @PathVariable String uploadId, @PathVariable String index, HttpServletRequest request)
      throws IOException { // 上传一个分片。
    int position;
    try {
      position = Integer.parseInt(index);
    } catch (NumberFormatException e) {
      throw new ApiException(422, "VALIDATION_FAILED", "分片序号必须是整数");
    }
    return reply(200, "分片已接收", uploads.part(uploadId, position, request), request);
  }

  /**
   * 查询会话进度，返回已收与缺失分片，供前端断点续传。
   * <p>HTTP 接口：{@code GET /api/v1/files/uploads/{uploadId}}；操作标识：{@code op910}。</p>
   *
   * @param uploadId 上传会话标识
   * @param request 当前 HTTP 请求
   * @return 200 与 UploadSession
   */
  @GetMapping("/api/v1/files/uploads/{uploadId}")
  public ResponseEntity<?> op910(@PathVariable String uploadId, HttpServletRequest request) { // 查询会话进度。
    return reply(200, "上传会话状态", uploads.status(uploadId, request), request);
  }

  /**
   * 合并全部分片为最终文件，校验长度与摘要后登记 files 记录；重复调用返回已合并结果。
   * <p>HTTP 接口：{@code POST /api/v1/files/uploads/{uploadId}/complete}；操作标识：{@code op911}。</p>
   *
   * @param uploadId 上传会话标识
   * @param request 当前 HTTP 请求
   * @return 201 与 ChunkedFile；分片不全返回 409；校验失败返回 422
   */
  @PostMapping("/api/v1/files/uploads/{uploadId}/complete")
  public ResponseEntity<?> op911(@PathVariable String uploadId, HttpServletRequest request) { // 合并分片。
    return reply(201, "文件已合并", uploads.complete(uploadId, request), request);
  }

  /**
   * 取消上传会话并删除已写入的分片。
   * <p>HTTP 接口：{@code DELETE /api/v1/files/uploads/{uploadId}}；操作标识：{@code op912}。</p>
   *
   * @param uploadId 上传会话标识
   * @param request 当前 HTTP 请求
   * @return 204 无响应体
   */
  @DeleteMapping("/api/v1/files/uploads/{uploadId}")
  public ResponseEntity<?> op912(@PathVariable String uploadId, HttpServletRequest request) { // 取消上传会话。
    uploads.cancel(uploadId, request);
    return ResponseEntity.noContent().build();
  }

  /**
   * 按契约包装成功响应，保持 {@code code/message/data/traceId} 四段结构与统一执行器一致。
   *
   * @param status HTTP 状态码
   * @param message 成功说明
   * @param data 业务数据
   * @param request 当前 HTTP 请求，用于取 traceId
   * @return 包含状态码与响应体的接口响应
   */
  private static ResponseEntity<?> reply(
      int status, String message, Object data, HttpServletRequest request) { // 包装成功响应。
    return ResponseEntity.status(status)
        .body(
            obj(
                "code",
                "OK",
                "message",
                message,
                "data",
                data,
                "traceId",
                request.getAttribute("traceId")));
  }
}