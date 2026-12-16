package com.kaoyan.ai.infrastructure.bootstrap;

import static com.kaoyan.ai.common.util.Jsons.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.kaoyan.ai.repository.record.RecordRepository;
import com.kaoyan.ai.service.catalog.ProfessionalCategories;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** 基础知识是正式公共目录数据，独立于演示账号种子；只补缺失记录，重启不覆盖维护数据。 */
@Component
public class SharedProfessionalKnowledgeInitializer implements ApplicationRunner {
  private final RecordRepository db;
  public SharedProfessionalKnowledgeInitializer(RecordRepository db) { this.db = db; }

  @Override @Transactional
  public void run(ApplicationArguments args) {
    JsonNode definitions = ProfessionalCategories.definitions();
    String edition = definitions.path("version").asText();
    for (JsonNode category : definitions.path("categories")) {
      String discipline = category.path("key").asText();
      int subjectOrder = 0;
      for (JsonNode subject : category.path("subjects")) {
        String key = discipline + ":" + subject.path("key").asText();
        String id = ProfessionalCategories.stableId(key);
        ArrayNode nodes = arr();
        int chapterOrder = 0;
        for (JsonNode chapter : subject.path("chapters")) {
          String root = ProfessionalCategories.stableId(key + ":chapter:" + chapterOrder);
          nodes.add(node(root, null, id, chapter.path("name").asText(), 0, chapterOrder));
          int topicOrder = 0;
          for (JsonNode topic : chapter.path("topics")) {
            String topicId = ProfessionalCategories.stableId(key + ":chapter:" + chapterOrder + ":topic:" + topicOrder);
            nodes.add(node(topicId, root, id, topic.asText(), 1, topicOrder++));
          }
          chapterOrder++;
        }
        createIfMissing("knowledge_trees", id, obj("subjectId", id, "name", subject.path("name").asText(), "examType", "professional",
            "edition", edition, "nodes", nodes, "sources", arr(), "scope", "discipline",
            "discipline", discipline, "curriculumVersion", edition));
        createIfMissing("subjects", id, obj("id", id, "name", subject.path("name").asText(),
            "discipline", discipline, "scope", "discipline", "curriculumVersion", edition,
            "order", subjectOrder++, "bookIds", arr()));
      }
    }
  }

  private ObjectNode node(String id, String parent, String subject, String name, int depth, int order) {
    return obj("id", id, "parentId", parent, "subjectId", subject, "name", name,
        "depth", depth, "order", order, "prerequisiteIds", arr(), "category", "concept",
        "level", depth + 1, "knowledgeVersion", 1);
  }

  private void createIfMissing(String table, String id, ObjectNode value) {
    if (db.find(table, id, "public").isPresent()) return;
    try { db.create(table, id, "public", value); }
    catch (DuplicateKeyException concurrentStartup) { /* 多实例首次启动时，同一个固定标识只写入一次。 */ }
  }
}
