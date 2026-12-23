package com.kaoyan.ai.service.job.impl;

import static com.kaoyan.ai.common.util.Jsons.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.kaoyan.ai.repository.record.RecordRepository;
import com.kaoyan.ai.service.event.EventService;
import com.kaoyan.ai.service.job.PolicyImportService;
import com.kaoyan.ai.web.contract.ContractRegistry;
import java.time.LocalDate;
import java.util.Optional;
import org.jsoup.Jsoup;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.mockito.ArgumentCaptor;

class OfficialPolicyCollectorTests {
  private static final String URL = "https://yz.chsi.com.cn/kyzx/jybzc/202609/20260924/2293971511.html";

  @Test
  void parsesExplicitNationalDatesAndLeavesUnspecifiedDatesUnknown() throws Exception {
    var page = Jsoup.parse("""
        <div class="title-box"><h2>2027年全国硕士研究生招生工作管理规定</h2></div>
        <div class="news-msg"><span>来源：教育部</span></div>
        <div class="detail"><p>报名时间为2026年10月15日至10月24日。</p>
        <p>初试时间为2026年12月19日至20日。</p><p>考前十天左右下载准考证。</p></div>
        """, URL);
    verifyArticle(page);
  }

  @Test
  @EnabledIfSystemProperty(named = "policy.live-test", matches = "true")
  void parsesLiveOfficialAnnouncement() throws Exception {
    verifyArticle(Jsoup.connect(URL).timeout(15000).get());
  }

  @Test
  @EnabledIfSystemProperty(named = "policy.live-test", matches = "true")
  void discoversAndValidatesCurrentOfficialFeed() throws Exception {
    RecordRepository db = mock(RecordRepository.class);
    when(db.fingerprint(any())).thenReturn("a".repeat(64));
    PolicyImportService importer = mock(PolicyImportService.class);
    var contract = new ContractRegistry();
    doAnswer(invocation -> {
      contract.model("Notice", invocation.getArgument(0));
      ArrayNode milestones = invocation.getArgument(1);
      for (var mark : milestones) contract.model("Milestone", mark);
      return null;
    }).when(importer).importOfficial(any(), any());
    new OfficialPolicyCollector(importer, db, true).refresh();
    verify(importer, atLeastOnce()).importOfficial(any(), any());
  }

  private void verifyArticle(org.jsoup.nodes.Document page) throws Exception {
    RecordRepository db = mock(RecordRepository.class);
    when(db.fingerprint(any())).thenReturn("a".repeat(64));
    PolicyImportService importer = mock(PolicyImportService.class);
    var collector = new OfficialPolicyCollector(importer, db, true);
    assertTrue(collector.importArticle(page, URL, LocalDate.of(2026, 9, 24)));
    var notice = ArgumentCaptor.forClass(ObjectNode.class);
    var marks = ArgumentCaptor.forClass(ArrayNode.class);
    verify(importer).importOfficial(notice.capture(), marks.capture());
    var contract = new ContractRegistry();
    contract.model("Notice", notice.getValue());
    assertEquals(2027, notice.getValue().path("year").asInt());
    assertEquals(URL, notice.getValue().path("sources").path(0).path("url").asText());
    assertEquals(2, marks.getValue().size());
    for (var mark : marks.getValue()) {
      contract.model("Milestone", mark);
      assertTrue(mark.path("verified").asBoolean());
      switch (mark.path("type").asText()) {
        case "registration" -> assertEquals("2026-10-14T16:00:00Z", mark.path("startsAt").asText());
        case "exam" -> assertEquals("2026-12-18T16:00:00Z", mark.path("startsAt").asText());
        default -> fail("不应从模糊公告推算日期");
      }
    }
  }

  @Test
  void matchesSchoolAndRegionalAudience() {
    var audience = new com.kaoyan.ai.service.news.NewsAudience(
        java.util.Set.of("p"), java.util.Set.of("四川"), java.util.Set.of("四川大学"));
    assertTrue(audience.matches(obj("category", "policy", "programId", null, "region", null)));
    assertFalse(audience.matches(obj("category", "policy", "programId", null, "region", "北京")));
    assertTrue(audience.matches(obj("category", "schoolNotice", "programId", null, "region", null,
        "title", "四川大学招生通知")));
    assertFalse(audience.matches(obj("category", "schoolNotice", "programId", null, "region", null,
        "title", "北京大学招生通知")));
  }

  @Test
  void duplicateRetrievalDoesNotCreateNewVersion() {
    RecordRepository db = mock(RecordRepository.class);
    var service = new PolicyImportServiceImpl("", db, mock(ContractRegistry.class), mock(EventService.class));
    ObjectNode existing = obj("id", OfficialPolicyCollector.stableId(URL), "title", "政策", "version", 1,
        "sources", arr(obj("url", URL, "version", "hash", "retrievedAt", "2026-09-24T00:00:00Z")));
    ObjectNode repeated = existing.deepCopy();
    ((ObjectNode) repeated.path("sources").get(0)).put("retrievedAt", "2026-09-25T00:00:00Z");
    when(db.find("notices", existing.path("id").asText(), "public")).thenReturn(Optional.of(existing));
    service.importOfficial(repeated, arr());
    verify(db, never()).update(anyString(), anyString(), anyString(), any(), anyInt());
    verify(db, never()).create(anyString(), anyString(), anyString(), any());
  }

  @Test
  void restrictsOfficialLinksAndRecognizesRegionalNotices() {
    assertEquals(URL, OfficialPolicyCollector.articleUrl(URL + "?test=1"));
    assertNull(OfficialPolicyCollector.articleUrl("https://example.com/kyzx/jybzc/202609/20260924/2293971511.html"));
    assertEquals("四川", OfficialPolicyCollector.region("四川省2027年研考公告", "四川省教育考试院"));
    assertNull(OfficialPolicyCollector.region("2027年全国硕士研究生招生考试公告", "教育部"));
  }
}
