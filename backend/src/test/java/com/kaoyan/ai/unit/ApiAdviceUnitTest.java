/**
 * 文件说明：全局异常处理的单元测试，重点验证 SSE 客户端接受类型下 429 仍返回 JSON 而非 500。
 */
package com.kaoyan.ai.unit;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.kaoyan.ai.common.exception.ApiException;
import com.kaoyan.ai.web.advice.ApiAdvice;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@DisplayName("ApiAdvice SSE 限流响应（单元测试）")
class ApiAdviceUnitTest {

  @RestController
  static class EventController {
    @GetMapping("/api/v1/events")
    SseEmitter events() {
      throw new ApiException(429, "RATE_LIMITED", "事件连接过多");
    }
  }

  @Test
  @DisplayName("SSE 客户端收到 429 时应返回 JSON 错误体而不是 500")
  void rateLimitedSseResponseUsesJsonContentType() throws Exception {
    MockMvc mvc =
        MockMvcBuilders.standaloneSetup(new EventController())
            .setControllerAdvice(new ApiAdvice())
            .build();
    mvc.perform(get("/api/v1/events").accept(MediaType.TEXT_EVENT_STREAM))
        .andExpect(status().isTooManyRequests())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.code").value("RATE_LIMITED"))
        .andExpect(jsonPath("$.message").value("事件连接过多"));
  }
}