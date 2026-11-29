/**
 * 文件说明：接口错误类型及基础类型判断工具，供请求层和业务层统一识别异常。
 */
/**
 * 统一接口异常，保存业务错误码、HTTP 状态和追踪标识，供客户端与页面分支处理。
 */
export class ApiError extends Error {
  /**
   * 创建错误或测试对象，保存后续处理需要的上下文信息。
   *
   * @param message 消息内容或错误说明
   * @param code 业务错误码、验证码或班级码，按当前操作使用
   * @param traceId 当前流程的 traceId 输入，类型为 string
   * @param status 当前任务、请求或返回状态
   */
  constructor(
    message: string,
    public code = 'REQUEST_ERROR',
    public traceId?: string,
    public status?: number,
  ) {
    super(message);
    this.name = 'ApiError';
  }
}
/**
 * 判断未知值是否为非空对象，供后续响应字段校验使用。
 *
 * @param value 待校验、转换或保存的当前值
 * @returns 上述处理生成的值；结构由方法返回类型或调用的接口契约约束
 */
export function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value);
}
