/**
 * 文件说明：按需导出实际数据库题目元数据覆盖率，供开发验收复核。
 */
package com.kaoyan.ai.infrastructure.bootstrap;

import static com.kaoyan.ai.common.util.Jsons.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.kaoyan.ai.service.catalog.CatalogService;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** 按需导出实际数据库题目元数据覆盖率，供开发验收复核。 */
@Component
@Order(org.springframework.core.Ordered.LOWEST_PRECEDENCE)
@ConditionalOnProperty(name = "app.learning.audit-output")
public class LearningMetadataAudit implements ApplicationRunner {
  private final JdbcTemplate jdbc;
  private final CatalogService catalog;
  private final String output;
  public LearningMetadataAudit(JdbcTemplate jdbc, CatalogService catalog,
      @Value("${app.learning.audit-output}") String output) { // 初始化LearningMetadataAudit，保存依赖或初始数据。
    this.jdbc = jdbc; this.catalog = catalog; this.output = output;
  }
  @Override
  public void run(ApplicationArguments args) throws Exception { // 在启动时检查学习题库的知识点等元数据。
    int total = 0, missingSubject = 0, missingLeaf = 0, missingKind = 0, missingDifficulty = 0;
    int eligible = 0, duplicateQuestionIds = 0, duplicateVersionIds = 0;
    Set<String> questionIds = new HashSet<>(), versionIds = new HashSet<>();
    ObjectNode subjects = obj();
    for (String payload : jdbc.queryForList("SELECT payload FROM questions", String.class)) {
      JsonNode q = parse(payload).path("question");
      total++;
      String subject = q.path("subjectId").asText();
      subjects.put(subject, subjects.path(subject).asInt() + 1);
      boolean leaf = catalog.isLeafKnowledge(subject, q.path("knowledgeId").asText());
      boolean difficulty = CatalogService.difficultyGrade(q.path("difficulty").asText()) != null;
      if (subject.isBlank()) missingSubject++;
      if (!leaf) missingLeaf++;
      if (q.path("kind").asText().isBlank()) missingKind++;
      if (!difficulty) missingDifficulty++;
      if (leaf && difficulty && !subject.isBlank() && !q.path("kind").asText().isBlank()) eligible++;
      if (!questionIds.add(q.path("id").asText())) duplicateQuestionIds++;
      if (!versionIds.add(q.path("versionId").asText())) duplicateVersionIds++;
    }
    ObjectNode report = obj("generatedAt", now(), "total", total, "missingSubject", missingSubject,
        "missingReliableLeaf", missingLeaf, "missingKind", missingKind,
        "missingDifficulty", missingDifficulty, "eligibleForExactMatching", eligible,
        "duplicateQuestionIds", duplicateQuestionIds, "duplicateVersionIds", duplicateVersionIds,
        "subjects", subjects);
    Path destination = Path.of(output);
    Files.createDirectories(destination.toAbsolutePath().getParent());
    Files.writeString(destination, report.toPrettyString());
  }
}
