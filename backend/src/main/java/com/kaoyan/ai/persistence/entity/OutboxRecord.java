/**
 * 文件说明：事务事件 outbox 行映射，保存用户、事件类型与 JSON 负载，并接收数据库生成的事件序号。
 */
package com.kaoyan.ai.persistence.entity;

/**
 * 自增键由 MyBatis 回填，数据库负载以原始 JSON 字符串存取。
 * 事务事件 outbox 行映射，保存用户、事件类型与 JSON 负载，并接收数据库生成的事件序号。
 * <p>主要协作依赖：{@code Long id}。</p>
 */
public class OutboxRecord {
  private Long id;
  private String ownerId;
  private String eventType;
  private String payload;
  /**
   * 读取记录主键，供映射、序列化或配置使用。
   *
   * @return 本方法计算、读取或保存后返回的数值；单位和含义见方法说明
   */
  public Long getId() { // 读取记录主键，供映射、序列化或配置使用。
     return id; }
  /**
   * 设置记录主键，供配置绑定或结果映射使用。
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   */
  public void setId(Long id) { // 设置记录主键，供配置绑定或结果映射使用。
     this.id = id; }
  /**
   * 读取资源所属用户 ID，供映射、序列化或配置使用。
   *
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   */
  public String getOwnerId() { // 读取资源所属用户 ID，供映射、序列化或配置使用。
     return ownerId; }
  /**
   * 设置资源所属用户 ID，供配置绑定或结果映射使用。
   *
   * @param ownerId 记录所属用户 ID
   */
  public void setOwnerId(String ownerId) { // 设置资源所属用户 ID，供配置绑定或结果映射使用。
     this.ownerId = ownerId; }
  /**
   * 读取事件类型，供映射、序列化或配置使用。
   *
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   */
  public String getEventType() { // 读取事件类型，供映射、序列化或配置使用。
     return eventType; }
  /**
   * 设置事件类型，供配置绑定或结果映射使用。
   *
   * @param eventType 事件类型编码
   */
  public void setEventType(String eventType) { // 设置事件类型，供配置绑定或结果映射使用。
     this.eventType = eventType; }
  /**
   * 读取事件 JSON 正文，供映射、序列化或配置使用。
   *
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   */
  public String getPayload() { // 读取事件 JSON 正文，供映射、序列化或配置使用。
     return payload; }
  /**
   * 设置事件 JSON 正文，供配置绑定或结果映射使用。
   *
   * @param payload 待保存或推送的 JSON 负载
   */
  public void setPayload(String payload) { // 设置事件 JSON 正文，供配置绑定或结果映射使用。
     this.payload = payload; }
}
