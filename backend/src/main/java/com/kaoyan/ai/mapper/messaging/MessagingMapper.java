/**
 * 文件说明：站内消息 MyBatis 接口，访问好友关系、聊天记录、会话、已读游标及系统通知。
 */
package com.kaoyan.ai.mapper.messaging;

import com.kaoyan.ai.model.messaging.dto.projection.MessagingModels.*;
import java.util.List;
import org.apache.ibatis.annotations.*;

/**
 * 站内消息 MyBatis 接口，访问好友关系、聊天记录、会话、已读游标及系统通知。
 * <p>持久化实现：SQL 直接定义在接口方法的 MyBatis 注解中。 参数使用绑定方式传入；行锁和版本条件由具体语句决定。</p>
 */
@Mapper
public interface MessagingMapper {
  String ELIGIBLE = "account_status='ENABLED' AND EXISTS (SELECT 1 FROM sys_user_roles r WHERE r.user_id=app_users.id AND r.role_code IN ('STUDENT','TEACHER'))";
  /**
   * 查询app_users记录。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param q 用户检索关键字
   * @return 与 SQL 条件匹配的结果列表，无匹配记录时为空列表
   */
  @Select("SELECT id,display_name FROM app_users WHERE " + ELIGIBLE + " AND (id=#{q} OR email=#{q}) AND id<>#{user} LIMIT 10")
  List<Person> search(String user, String q); // 查询app_users记录。
  /**
   * 查询app_users记录。SQL 绑定条件或写入字段包含 id。
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @return SQL 查询或写入的返回值（{@code Person}）；未匹配时的空值由调用方按业务处理
   */
  @Select("SELECT id,display_name FROM app_users WHERE id=#{id} AND " + ELIGIBLE)
  Person person(String id); // 查询app_users记录。
  /**
   * 查询app_users记录。使用 FOR UPDATE 锁定行，必须在需要串行化的事务中调用。SQL 绑定条件或写入字段包含 id。
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @return SQL 查询或写入的返回值（{@code String}）；未匹配时的空值由调用方按业务处理
   */
  @Select("SELECT id FROM app_users WHERE id=#{id} FOR UPDATE") String lockUser(String id); // 查询app_users记录。
  /**
   * 查询message_friendships记录。SQL 绑定条件或写入字段包含 low、high。
   *
   * @param low 按约定顺序排列后的较小用户 ID
   * @param high 按约定顺序排列后的较大用户 ID
   * @return SQL 条件匹配的记录数量或计数结果
   */
  @Select("SELECT COUNT(*) FROM message_friendships WHERE user_low=#{low} AND user_high=#{high}")
  int friends(String low, String high); // 查询message_friendships记录。
  /**
   * 查询message_friendships、app_users记录。SQL 绑定条件或写入字段包含 user。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @return 与 SQL 条件匹配的结果列表，无匹配记录时为空列表
   */
  @Select("SELECT u.id,u.display_name FROM message_friendships f JOIN app_users u ON u.id=CASE WHEN f.user_low=#{user} THEN f.user_high ELSE f.user_low END WHERE f.user_low=#{user} OR f.user_high=#{user} ORDER BY u.display_name,u.id")
  List<Person> friendsOf(String user); // 查询message_friendships、app_users记录。
  /**
   * 写入message_friendships记录。SQL 绑定条件或写入字段包含 low、high、now。
   *
   * @param low 按约定顺序排列后的较小用户 ID
   * @param high 按约定顺序排列后的较大用户 ID
   * @param now 本次处理采用的当前时刻
   */
  @Insert("INSERT INTO message_friendships(user_low,user_high,created_at) VALUES(#{low},#{high},#{now})")
  void addFriend(String low, String high, String now); // 写入message_friendships记录。
  /**
   * 删除message_friendships记录。SQL 绑定条件或写入字段包含 low、high。
   *
   * @param low 按约定顺序排列后的较小用户 ID
   * @param high 按约定顺序排列后的较大用户 ID
   */
  @Delete("DELETE FROM message_friendships WHERE user_low=#{low} AND user_high=#{high}") void removeFriend(String low, String high); // 删除message_friendships记录。
  /**
   * 删除双方之间的全部聊天记录。SQL 绑定条件或写入字段包含 user、peer。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param peer 聊天对方用户 ID
   */
  @Delete("DELETE FROM message_chat_records WHERE (sender_id=#{user} AND recipient_id=#{peer}) OR (sender_id=#{peer} AND recipient_id=#{user})")
  void removeChatRecords(String user, String peer); // 删除双方之间的全部聊天记录。
  /**
   * 删除双方各自的已读游标。SQL 绑定条件或写入字段包含 user、peer。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param peer 聊天对方用户 ID
   */
  @Delete("DELETE FROM message_read_positions WHERE (owner_id=#{user} AND peer_id=#{peer}) OR (owner_id=#{peer} AND peer_id=#{user})")
  void removeReadPositions(String user, String peer); // 删除双方各自的已读游标。
  /**
   * 查询message_friend_requests记录。SQL 绑定条件或写入字段包含 low、high。
   *
   * @param low 按约定顺序排列后的较小用户 ID
   * @param high 按约定顺序排列后的较大用户 ID
   * @return SQL 查询或写入的返回值（{@code FriendRequest}）；未匹配时的空值由调用方按业务处理
   */
  @Select("SELECT id,sender_id,recipient_id,'' AS display_name,greeting,status,updated_at FROM message_friend_requests WHERE user_low=#{low} AND user_high=#{high}")
  FriendRequest pairRequest(String low, String high); // 查询message_friend_requests记录。
  /**
   * 查询message_friend_requests记录。SQL 绑定条件或写入字段包含 id。
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @return SQL 查询或写入的返回值（{@code FriendRequest}）；未匹配时的空值由调用方按业务处理
   */
  @Select("SELECT id,sender_id,recipient_id,'' AS display_name,greeting,status,updated_at FROM message_friend_requests WHERE id=#{id}")
  FriendRequest request(String id); // 查询message_friend_requests记录。
  /**
   * 查询message_friend_requests、app_users记录。SQL 绑定条件或写入字段包含 user。通过 SQL 限制结果数量或执行分页。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @return 与 SQL 条件匹配的结果列表，无匹配记录时为空列表
   */
  @Select("SELECT r.id,r.sender_id,r.recipient_id,u.display_name,r.greeting,r.status,r.updated_at FROM message_friend_requests r JOIN app_users u ON u.id=CASE WHEN r.sender_id=#{user} THEN r.recipient_id ELSE r.sender_id END WHERE r.sender_id=#{user} OR r.recipient_id=#{user} ORDER BY r.updated_at DESC LIMIT 100")
  List<FriendRequest> requests(String user); // 查询message_friend_requests、app_users记录。
  /**
   * 写入message_friend_requests记录。SQL 绑定条件或写入字段包含 id、low、high、sender、recipient、greeting、now。
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param low 按约定顺序排列后的较小用户 ID
   * @param high 按约定顺序排列后的较大用户 ID
   * @param sender 发送方用户 ID
   * @param recipient 接收方用户 ID
   * @param greeting 好友申请验证留言
   * @param now 本次处理采用的当前时刻
   */
  @Insert("INSERT INTO message_friend_requests(id,user_low,user_high,sender_id,recipient_id,greeting,status,updated_at) VALUES(#{id},#{low},#{high},#{sender},#{recipient},#{greeting},'pending',#{now})")
  void insertRequest(String id, String low, String high, String sender, String recipient, String greeting, String now); // 写入message_friend_requests记录。
  /**
   * 更新message_friend_requests记录。SQL 绑定条件或写入字段包含 id、sender、recipient、greeting、now、low、high。
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param low 按约定顺序排列后的较小用户 ID
   * @param high 按约定顺序排列后的较大用户 ID
   * @param sender 发送方用户 ID
   * @param recipient 接收方用户 ID
   * @param greeting 好友申请验证留言
   * @param now 本次处理采用的当前时刻
   */
  @Update("UPDATE message_friend_requests SET id=#{id},sender_id=#{sender},recipient_id=#{recipient},greeting=#{greeting},status='pending',updated_at=#{now} WHERE user_low=#{low} AND user_high=#{high}")
  void renewRequest(String id, String low, String high, String sender, String recipient, String greeting, String now); // 更新message_friend_requests记录。
  /**
   * 更新message_friend_requests记录。SQL 绑定条件或写入字段包含 status、now、id。
   *
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @param status HTTP 状态码或业务状态值，具体类型见签名
   * @param now 本次处理采用的当前时刻
   */
  @Update("UPDATE message_friend_requests SET status=#{status},updated_at=#{now} WHERE id=#{id}") void respond(String id, String status, String now); // 更新message_friend_requests记录。
  /**
   * 查询message_chat_records记录。SQL 绑定条件或写入字段包含 user、client。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param client 客户端生成的消息幂等标识
   * @return SQL 查询或写入的返回值（{@code Chat}）；未匹配时的空值由调用方按业务处理
   */
  @Select("SELECT id,sender_id,recipient_id,client_id,content,created_at FROM message_chat_records WHERE sender_id=#{user} AND client_id=#{client}")
  Chat byClient(String user, String client); // 查询message_chat_records记录。
  /**
   * 写入message_chat_records记录。SQL 绑定条件或写入字段包含 user、peer、client、content、now。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param peer 聊天对方用户 ID
   * @param client 客户端生成的消息幂等标识
   * @param content 聊天、作业或通知的正文内容
   * @param now 本次处理采用的当前时刻
   */
  @Insert("INSERT INTO message_chat_records(sender_id,recipient_id,client_id,content,created_at) VALUES(#{user},#{peer},#{client},#{content},#{now})")
  void send(String user, String peer, String client, String content, String now); // 写入message_chat_records记录。
  /**
   * 查询message_chat_records记录。SQL 绑定条件或写入字段包含 user、peer、before、limit。通过 SQL 限制结果数量或执行分页。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param peer 聊天对方用户 ID
   * @param before 分页消息游标或变更前值
   * @param limit 允许返回的最大条数
   * @return 与 SQL 条件匹配的结果列表，无匹配记录时为空列表
   */
  @Select("SELECT id,sender_id,recipient_id,client_id,content,created_at FROM message_chat_records WHERE ((sender_id=#{user} AND recipient_id=#{peer}) OR (sender_id=#{peer} AND recipient_id=#{user})) AND id<#{before} ORDER BY id DESC LIMIT #{limit}")
  List<Chat> history(String user, String peer, long before, int limit); // 查询message_chat_records记录。
  /**
   * 查询message_chat_records记录。SQL 绑定条件或写入字段包含 id、user、peer。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param peer 聊天对方用户 ID
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @return SQL 条件匹配的记录数量或计数结果
   */
  @Select("SELECT COUNT(*) FROM message_chat_records WHERE id=#{id} AND ((sender_id=#{user} AND recipient_id=#{peer}) OR (sender_id=#{peer} AND recipient_id=#{user}))")
  int ownsMessage(String user, String peer, long id); // 查询message_chat_records记录。
  /**
   * 查询message_read_positions记录。SQL 绑定条件或写入字段包含 user、peer。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param peer 聊天对方用户 ID
   * @return SQL 查询或写入的返回值（{@code Long}）；未匹配时的空值由调用方按业务处理
   */
  @Select("SELECT last_read_id FROM message_read_positions WHERE owner_id=#{user} AND peer_id=#{peer}")
  Long readPosition(String user, String peer); // 查询message_read_positions记录。
  /**
   * 写入message_read_positions记录。SQL 绑定条件或写入字段包含 user、peer、id。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param peer 聊天对方用户 ID
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   */
  @Insert("INSERT INTO message_read_positions(owner_id,peer_id,last_read_id) VALUES(#{user},#{peer},#{id})")
  void insertRead(String user, String peer, long id); // 写入message_read_positions记录。
  /**
   * 更新message_read_positions记录。SQL 绑定条件或写入字段包含 id、user、peer。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param peer 聊天对方用户 ID
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   */
  @Update("UPDATE message_read_positions SET last_read_id=#{id} WHERE owner_id=#{user} AND peer_id=#{peer} AND last_read_id<#{id}")
  void updateRead(String user, String peer, long id); // 更新message_read_positions记录。
  /**
   * 查询message_chat_records、app_users、message_read_positions记录。SQL 绑定条件或写入字段包含 user。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @return 与 SQL 条件匹配的结果列表，无匹配记录时为空列表
   */
  @Select("SELECT u.id,u.display_name,m.content,m.created_at,m.id AS last_id,(SELECT COUNT(*) FROM message_chat_records c WHERE c.sender_id=u.id AND c.recipient_id=#{user} AND c.id>COALESCE(r.last_read_id,0)) AS unread FROM app_users u JOIN message_chat_records m ON m.id=(SELECT MAX(c.id) FROM message_chat_records c WHERE (c.sender_id=#{user} AND c.recipient_id=u.id) OR (c.sender_id=u.id AND c.recipient_id=#{user})) LEFT JOIN message_read_positions r ON r.owner_id=#{user} AND r.peer_id=u.id ORDER BY m.id DESC")
  List<Conversation> conversations(String user); // 查询message_chat_records、app_users、message_read_positions记录。
  /**
   * 查询message_chat_records、message_read_positions记录。SQL 绑定条件或写入字段包含 user。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @return SQL 条件匹配的记录数量或计数结果
   */
  @Select("SELECT COUNT(*) FROM message_chat_records m LEFT JOIN message_read_positions r ON r.owner_id=#{user} AND r.peer_id=m.sender_id WHERE m.recipient_id=#{user} AND m.id>COALESCE(r.last_read_id,0)")
  long unreadChats(String user); // 查询message_chat_records、message_read_positions记录。
  /**
   * 查询message_teaching_notices记录。SQL 绑定条件或写入字段包含 user。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @return SQL 条件匹配的记录数量或计数结果
   */
  @Select("SELECT COUNT(*) FROM message_teaching_notices WHERE owner_id=#{user} AND is_read=FALSE") long unreadNotices(String user); // 查询message_teaching_notices记录。
  /**
   * 查询message_friend_requests记录。SQL 绑定条件或写入字段包含 user。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @return SQL 条件匹配的记录数量或计数结果
   */
  @Select("SELECT COUNT(*) FROM message_friend_requests WHERE recipient_id=#{user} AND status='pending'") long pending(String user); // 查询message_friend_requests记录。
  /**
   * 查询message_chat_records记录。SQL 绑定条件或写入字段包含 user。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @return SQL 查询或写入的返回值（{@code long}）；未匹配时的空值由调用方按业务处理
   */
  @Select("SELECT COALESCE(MAX(id),0) FROM message_chat_records WHERE sender_id=#{user} OR recipient_id=#{user}") long latestChat(String user); // 查询message_chat_records记录。
  /**
   * 查询message_teaching_notices记录。SQL 绑定条件或写入字段包含 user。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @return SQL 查询或写入的返回值（{@code long}）；未匹配时的空值由调用方按业务处理
   */
  @Select("SELECT COALESCE(MAX(id),0) FROM message_teaching_notices WHERE owner_id=#{user}") long latestNotice(String user); // 查询message_teaching_notices记录。
  /**
   * 查询message_friend_requests记录。SQL 绑定条件或写入字段包含 user。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @return SQL 查询或写入的返回值（{@code String}）；未匹配时的空值由调用方按业务处理
   */
  @Select("SELECT COALESCE(MAX(updated_at),'') FROM message_friend_requests WHERE sender_id=#{user} OR recipient_id=#{user}") String requestRevision(String user); // 查询message_friend_requests记录。
  /**
   * 查询message_read_positions记录。SQL 绑定条件或写入字段包含 user。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @return SQL 查询或写入的返回值（{@code long}）；未匹配时的空值由调用方按业务处理
   */
  @Select("SELECT COALESCE(SUM(last_read_id),0) FROM message_read_positions WHERE owner_id=#{user} OR peer_id=#{user}") long readRevision(String user); // 查询message_read_positions记录。
  /**
   * 写入message_teaching_notices记录。SQL 绑定条件或写入字段包含 owner、actor、task、kind、title、content、now。
   *
   * @param owner 资源所属用户或 public 公开归属
   * @param actor 执行管理动作的用户 ID
   * @param task 当前学习或教学任务
   * @param kind 后台任务或资源的业务种类
   * @param title 任务、通知或页面标题
   * @param content 聊天、作业或通知的正文内容
   * @param now 本次处理采用的当前时刻
   */
  @Insert("INSERT INTO message_teaching_notices(owner_id,actor_id,task_id,kind,title,content,created_at,is_read) VALUES(#{owner},#{actor},#{task},#{kind},#{title},#{content},#{now},FALSE)")
  void notifyTask(String owner, String actor, String task, String kind, String title, String content, String now); // 写入message_teaching_notices记录。
  /**
   * 查询message_teaching_notices、app_users记录。SQL 绑定条件或写入字段包含 user、before、limit。通过 SQL 限制结果数量或执行分页。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param before 分页消息游标或变更前值
   * @param limit 允许返回的最大条数
   * @return 与 SQL 条件匹配的结果列表，无匹配记录时为空列表
   */
  @Select("SELECT n.id,n.actor_id,u.display_name AS actor_name,n.task_id,n.kind,n.title,n.content,n.created_at,n.is_read AS `read` FROM message_teaching_notices n JOIN app_users u ON u.id=n.actor_id WHERE n.owner_id=#{user} AND n.id<#{before} ORDER BY n.id DESC LIMIT #{limit}")
  List<Notice> notices(String user, long before, int limit); // 查询message_teaching_notices、app_users记录。
  /**
   * 更新message_teaching_notices记录。SQL 绑定条件或写入字段包含 user、id。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param id 当前操作定位的资源标识，具体资源类型见方法说明
   * @return SQL 查询或写入的返回值（{@code int}）；未匹配时的空值由调用方按业务处理
   */
  @Update("UPDATE message_teaching_notices SET is_read=TRUE WHERE owner_id=#{user} AND id=#{id}") int readNotice(String user, long id); // 更新message_teaching_notices记录。
  /**
   * 判断指定教学通知是否归属于当前用户，用于「标记已读」重复调用仍返回成功。
   *
   * @param user 当前用户或记录所属用户的 ID
   * @param id 教学通知标识
   * @return 匹配记录数；0 表示通知不存在或不属于该用户
   */
  @Select("SELECT COUNT(*) FROM message_teaching_notices WHERE owner_id=#{user} AND id=#{id}") long ownsNotice(String user, long id); // 判断指定教学通知是否归属于当前用户，用于「标记已读」重复调用仍返回成功。
  /**
   * 更新message_teaching_notices记录。SQL 绑定条件或写入字段包含 user。
   *
   * @param user 当前用户或记录所属用户的 ID
   */
  @Update("UPDATE message_teaching_notices SET is_read=TRUE WHERE owner_id=#{user} AND is_read=FALSE") void readAllNotices(String user); // 更新message_teaching_notices记录。

  @Insert("INSERT INTO message_groups(id,name,owner_id,created_at) VALUES(#{id},#{name},#{owner},#{now})")
  void createGroup(String id, String name, String owner, String now);

  @Insert("INSERT INTO message_group_members(group_id,user_id,joined_at,last_read_id) VALUES(#{group},#{user},#{now},0)")
  void addGroupMember(String group, String user, String now);

  @Select("SELECT g.id,g.name,g.owner_id,(SELECT COUNT(*) FROM message_group_members x WHERE x.group_id=g.id) AS member_count FROM message_groups g WHERE g.id=#{id}")
  GroupInfo groupInfo(String id);

  @Select("SELECT COUNT(*) FROM message_group_members WHERE group_id=#{group} AND user_id=#{user}")
  int groupMember(String group, String user);

  @Select("SELECT u.id,u.display_name FROM message_group_members m JOIN app_users u ON u.id=m.user_id WHERE m.group_id=#{group} ORDER BY m.joined_at,u.id")
  List<Person> groupMembers(String group);

  @Select("SELECT user_id FROM message_group_members WHERE group_id=#{group}")
  List<String> groupMemberIds(String group);

  @Select("SELECT g.id,g.name,g.owner_id,(SELECT COUNT(*) FROM message_group_members x WHERE x.group_id=g.id) AS member_count,m.content,COALESCE(m.created_at,g.created_at) AS created_at,COALESCE(m.id,0) AS last_id,(SELECT COUNT(*) FROM message_group_messages x WHERE x.group_id=g.id AND x.id>mb.last_read_id AND x.sender_id<>#{user}) AS unread FROM message_group_members mb JOIN message_groups g ON g.id=mb.group_id LEFT JOIN message_group_messages m ON m.id=(SELECT MAX(x.id) FROM message_group_messages x WHERE x.group_id=g.id) WHERE mb.user_id=#{user} ORDER BY COALESCE(m.id,0) DESC,g.created_at DESC")
  List<GroupConversation> groupConversations(String user);

  @Select("SELECT COUNT(*) FROM message_group_messages m JOIN message_group_members mb ON mb.group_id=m.group_id AND mb.user_id=#{user} WHERE m.id>mb.last_read_id AND m.sender_id<>#{user}")
  long unreadGroupChats(String user);

  @Select("SELECT COUNT(*) FROM message_group_messages m JOIN message_group_members mb ON mb.group_id=m.group_id AND mb.user_id=#{user} WHERE m.group_id=#{group} AND m.id>mb.last_read_id AND m.sender_id<>#{user}")
  long unreadInGroup(String group, String user);

  @Select("SELECT COALESCE(MAX(m.id),0) FROM message_group_messages m JOIN message_group_members mb ON mb.group_id=m.group_id AND mb.user_id=#{user}")
  long latestGroupChat(String user);

  @Select("SELECT m.id,m.group_id,m.sender_id,u.display_name AS sender_name,m.client_id,m.content,m.created_at FROM message_group_messages m JOIN app_users u ON u.id=m.sender_id WHERE m.sender_id=#{user} AND m.client_id=#{client}")
  GroupChat groupMessageByClient(String user, String client);

  @Insert("INSERT INTO message_group_messages(group_id,sender_id,client_id,content,created_at) VALUES(#{group},#{user},#{client},#{content},#{now})")
  void sendGroup(String group, String user, String client, String content, String now);

  @Select("SELECT m.id,m.group_id,m.sender_id,u.display_name AS sender_name,m.client_id,m.content,m.created_at FROM message_group_messages m JOIN app_users u ON u.id=m.sender_id WHERE m.group_id=#{group} AND m.id<#{before} ORDER BY m.id DESC LIMIT #{limit}")
  List<GroupChat> groupHistory(String group, long before, int limit);

  @Select("SELECT COUNT(*) FROM message_group_messages WHERE group_id=#{group} AND id=#{id}")
  int ownsGroupMessage(String group, long id);

  @Select("SELECT last_read_id FROM message_group_members WHERE group_id=#{group} AND user_id=#{user}")
  Long groupReadPosition(String group, String user);

  @Update("UPDATE message_group_members SET last_read_id=#{id} WHERE group_id=#{group} AND user_id=#{user} AND last_read_id<#{id}")
  void updateGroupRead(String group, String user, long id);
}
