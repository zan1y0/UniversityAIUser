/**
 * 文件说明：浏览器会话存储安全封装，在存储不可用时提供可控的读取和保存行为。
 */
/**
 * 读取浏览器 sessionStorage，环境不允许存储时返回空值。
 *
 * @param key 字段名或浏览器存储键
 * @returns 上述处理生成的值；结构由方法返回类型或调用的接口契约约束
 */
export function sessionValue(key: string): string | null {
  try {
    return sessionStorage.getItem(key);
  } catch {
    return null;
  }
}
/**
 * 写入浏览器会话存储，并在存储被禁用时安全处理。
 *
 * @param key 字段名或浏览器存储键
 * @param value 待校验、转换或保存的当前值
 */
export function saveSessionValue(key: string, value: string): void {
  try {
    sessionStorage.setItem(key, value);
  } catch {
    /* 存储被禁用时仍允许本次页面会话运行。 */
  }
}
/**
 * 删除浏览器会话存储项，避免存储异常中断页面。
 *
 * @param key 字段名或浏览器存储键
 */
export function removeSessionValue(key: string): void {
  try {
    sessionStorage.removeItem(key);
  } catch {
    /* 无持久游标可删除。 */
  }
}
