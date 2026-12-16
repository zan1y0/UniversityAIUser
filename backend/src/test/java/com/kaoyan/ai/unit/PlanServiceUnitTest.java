/**
 * 文件说明：学习计划服务的 Mockito 单元测试（JUnit 5 + Mockito）。
 * 外部依赖（仓储、资料、目录、专注计时）全部打桩，重点验证资源归属约束与目标日期窗口。
 */
package com.kaoyan.ai.unit;

import static com.kaoyan.ai.common.util.Jsons.obj;
import static com.kaoyan.ai.common.util.Jsons.parse;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.kaoyan.ai.common.exception.ApiException;
import com.kaoyan.ai.common.util.Jsons;
import com.kaoyan.ai.repository.record.RecordRepository;
import com.kaoyan.ai.service.catalog.CatalogService;
import com.kaoyan.ai.service.dispatch.DomainContext;
import com.kaoyan.ai.service.plan.impl.PlanServiceImpl;
import com.kaoyan.ai.service.profile.ProfileService;
import com.kaoyan.ai.service.study.StudyFocusService;
import java.time.LocalDate;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
@DisplayName("PlanService 归属约束与目标日期窗口（单元测试）")
class PlanServiceUnitTest {

  @Mock RecordRepository db;
  @Mock ProfileService profiles;
  @Mock CatalogService catalog;
  @Mock StudyFocusService focus;
  @InjectMocks PlanServiceImpl service;

  private static DomainContext context(String user, String body) {
    return new DomainContext(user, Map.of(), parse("{}"), parse(body));
  }

  @Test
  @DisplayName("读取计划时把当前用户作为归属条件传给仓储")
  void get_passesOwnerToRepository() {
    given(db.get("plans", "p1", "u1")).willReturn(obj("id", "p1", "userId", "u1"));

    ObjectNode plan = service.get("u1", "p1");

    assertThat(plan.path("id").asText()).isEqualTo("p1");
    verify(db).get("plans", "p1", "u1");
  }

  @Test
  @DisplayName("访问他人或不存在计划时，仓储抛出的 404 原样上抛")
  void get_otherUsersPlan_404() {
    given(db.get("plans", "p2", "u1")).willThrow(ApiException.missing());

    assertThatThrownBy(() -> service.get("u1", "p2"))
        .isInstanceOf(ApiException.class)
        .satisfies(e -> {
          ApiException api = (ApiException) e;
          assertThat(api.status()).isEqualTo(404);
          assertThat(api.code()).isEqualTo("RESOURCE_NOT_FOUND");
        });
  }

  @Test
  @DisplayName("目标日期不晚于今天时拒绝，422 VALIDATION_FAILED，且不触达资料与目录")
  void generate_targetDateInPast_422() {
    LocalDate yesterday = Jsons.today().minusDays(1);
    DomainContext c = context("u1",
        "{\"targetDate\":\"" + yesterday + "\",\"dailyMinutes\":60,\"profileVersion\":1}");

    assertThatThrownBy(() -> service.generate(c, null))
        .isInstanceOf(ApiException.class)
        .satisfies(e -> {
          ApiException api = (ApiException) e;
          assertThat(api.status()).isEqualTo(422);
          assertThat(api.code()).isEqualTo("VALIDATION_FAILED");
          assertThat(api.getMessage()).contains("目标日期必须晚于今天");
        });
    verifyNoInteractions(profiles, catalog, focus);
  }

  @Test
  @DisplayName("目标日期超过三年时拒绝")
  void generate_targetDateTooFar_422() {
    LocalDate far = Jsons.today().plusYears(3).plusDays(1);
    DomainContext c = context("u1",
        "{\"targetDate\":\"" + far + "\",\"dailyMinutes\":60,\"profileVersion\":1}");

    assertThatThrownBy(() -> service.generate(c, null))
        .isInstanceOf(ApiException.class)
        .hasMessageContaining("目标日期必须晚于今天且在三年内");
  }

  @Test
  @DisplayName("目标日期不是合法 ISO 日期时抛解析异常")
  void generate_malformedDate() {
    DomainContext c = context("u1",
        "{\"targetDate\":\"not-a-date\",\"dailyMinutes\":60,\"profileVersion\":1}");

    assertThatThrownBy(() -> service.generate(c, null))
        .isInstanceOf(java.time.format.DateTimeParseException.class);
  }
}