/**
 * 文件说明：校验关键词搜索的服务层降级、参数校验和结构化筛选条件传递。
 */
package com.kaoyan.ai.service.catalog;

import com.kaoyan.ai.service.catalog.impl.ProgramSearchServiceImpl;
import com.kaoyan.ai.manager.catalog.ProgramSearchManager;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.kaoyan.ai.common.exception.ApiException;
import com.kaoyan.ai.common.util.Jsons;
import com.kaoyan.ai.infrastructure.search.ElasticsearchProperties;
import com.kaoyan.ai.infrastructure.search.ProgramSearchGateway;
import com.kaoyan.ai.model.catalog.query.ProgramSearchQuery;
import com.kaoyan.ai.model.catalog.dto.ProgramSearchResult;
import com.kaoyan.ai.repository.catalog.ProgramQueryRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;

class ProgramSearchServiceTests {
  private final ProgramQueryRepository repository = mock(ProgramQueryRepository.class);
  private final ElasticsearchProperties props = new ElasticsearchProperties();
  private final ObjectProvider<ProgramSearchGateway> gateways = mock(ObjectProvider.class);
  private final ProgramSearchService service =
      new ProgramSearchServiceImpl(repository, new ProgramSearchManager(props, gateways));

  @Test
  void blankKeywordNeverTouchesElasticsearch() { // 验证空关键词查询不调用 Elasticsearch。
    ObjectNode expected = Jsons.obj("items", Jsons.arr(), "total", 0);
    when(repository.search(any())).thenReturn(expected);

    JsonNode actual = service.search(Jsons.parse("{\"keyword\": \"   \",\"year\":2026}"));

    assertSame(expected, actual);
    verifyNoInteractions(gateways);
  }

  @Test
  void keywordOverLimitRejectedBeforeDependencyCheck() { // 验证超长关键词在检查搜索依赖前被拒绝。
    ApiException error =
        assertThrows(
            ApiException.class,
            () -> service.search(Jsons.parse("{\"keyword\":\"" + "计".repeat(101) + "\"}")));
    assertEquals(400, error.status());
    assertEquals("INVALID_REQUEST", error.code());
  }

  @Test
  void disabledElasticsearchReturnsDependencyUnavailable() { // 验证未启用搜索时返回依赖不可用错误。
    ApiException error =
        assertThrows(ApiException.class, () -> service.search(Jsons.parse("{\"keyword\":\"计算机\"}")));
    assertEquals(503, error.status());
    assertEquals("DEPENDENCY_UNAVAILABLE", error.code());
  }

  @Test
  void searchPassesOriginalFiltersAndReturnsProgramPageShape() { // 验证搜索保留原筛选条件并返回专业分页结构。
    props.setEnabled(true);
    ProgramSearchGateway gateway = mock(ProgramSearchGateway.class);
    when(gateways.getIfAvailable()).thenReturn(gateway);
    when(gateway.ready()).thenReturn(true);
    ArrayNode items = Jsons.MAPPER.createArrayNode().add(Jsons.obj("id", "p1"));
    when(gateway.search(any())).thenReturn(new ProgramSearchResult(items, 3));

    JsonNode result =
        service.search(
            Jsons.parse(
                """
                {"keyword":" 计算机 ","year":2026,"major":"计算机技术","school":"东南",
                 "region":"江苏","score":350,"difficulty":"high","page":2,"pageSize":10}
                """));

    assertEquals(3, result.path("total").asInt());
    assertEquals(2, result.path("page").asInt());
    assertEquals(10, result.path("pageSize").asInt());
    assertEquals("p1", result.path("items").get(0).path("id").asText());

    ArgumentCaptor<ProgramSearchQuery> captor = ArgumentCaptor.forClass(ProgramSearchQuery.class);
    verify(gateway).search(captor.capture());
    ProgramSearchQuery query = captor.getValue();
    assertEquals("计算机", query.keyword());
    assertEquals(2026, query.year());
    assertEquals("计算机技术", query.major());
    assertEquals("东南", query.school());
    assertEquals("江苏", query.region());
    assertEquals(350.0, query.score());
    assertEquals("high", query.difficulty());
    assertEquals(2, query.page());
    assertEquals(10, query.pageSize());
  }

  @Test
  void consecutiveUnreadyRequestsNeverSearch() {
    props.setEnabled(true);
    ProgramSearchGateway gateway = mock(ProgramSearchGateway.class);
    when(gateways.getIfAvailable()).thenReturn(gateway);
    when(gateway.ready()).thenReturn(false);

    for (int request = 0; request < 2; request++) {
      ApiException error = assertThrows(ApiException.class,
          () -> service.search(Jsons.obj("keyword", "计算机", "year", 2025)));
      assertEquals(503, error.status());
    }
    verify(gateway, times(1)).ready();
    verify(gateway, never()).search(any());
  }

  @Test
  void pageBeyondMaxResultWindowRejected() { // 验证拒绝超过最大结果窗口的分页请求。
    props.setEnabled(true);
    props.setMaxResultWindow(100);
    when(gateways.getIfAvailable()).thenReturn(mock(ProgramSearchGateway.class));
    ApiException error =
        assertThrows(
            ApiException.class,
            () -> service.search(Jsons.parse("{\"keyword\":\"计算机\",\"page\":2,\"pageSize\":60}")));
    assertEquals(400, error.status());
  }
}
