package com.kaoyan.ai.service.event;

import static com.kaoyan.ai.common.util.Jsons.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import jakarta.servlet.http.HttpServletRequest;
import java.util.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * EventService 的业务服务契约，实现位于 impl 包。
 */
public interface EventService {

  String publish(String user, String type, String resource, int version, JsonNode data);

  void notify(
        String user, String type, String resource, String title, String text, String eventId);

  SseEmitter subscribe(HttpServletRequest r);

  void deliver();

  void deliverToUser(String user);
}
