package com.kaoyan.ai.service.messaging;

import com.kaoyan.ai.model.messaging.bo.SendOutcome;
import static com.kaoyan.ai.common.util.Jsons.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.kaoyan.ai.model.messaging.dto.projection.MessagingModels.*;
import java.util.*;

/**
 * MessagingService 的业务服务契约，实现位于 impl 包。
 */
public interface MessagingService {

  JsonNode overview(String user);

  JsonNode search(String user, String query);

  JsonNode friends(String user);

  JsonNode requests(String user);

  JsonNode apply(String user, JsonNode body);

  JsonNode respond(String user, String id, JsonNode body);

  JsonNode removeFriend(String user, String peer);

  JsonNode conversations(String user);

  JsonNode history(String user, String peer, long before, int limit);

  JsonNode send(String user, String peer, JsonNode body);

  SendOutcome sendOutcome(String user, String peer, JsonNode body);

  JsonNode readChat(String user, String peer, JsonNode body);

  JsonNode groups(String user);

  JsonNode createGroup(String user, JsonNode body);

  JsonNode groupDetail(String user, String groupId);

  JsonNode groupHistory(String user, String groupId, long before, int limit);

  JsonNode sendGroup(String user, String groupId, JsonNode body);

  SendOutcome sendGroupOutcome(String user, String groupId, JsonNode body);

  JsonNode readGroup(String user, String groupId, JsonNode body);

  JsonNode notices(String user, long before, int limit);

  JsonNode readNotice(String user, long id);

  JsonNode readAllNotices(String user);

  void notifyTask(String owner, String actor, String task, String kind, String title, String content);
}
