package com.kaoyan.ai.infrastructure.bootstrap;

import static com.kaoyan.ai.common.util.Jsons.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.kaoyan.ai.repository.record.RecordRepository;
import com.kaoyan.ai.service.catalog.ProfessionalCategories;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 基础知识是正式公共目录数据，独立于演示账号种子；只补缺失记录，重启不覆盖维护数据。
 *
 * <p>除知识树与科目外，同时按 {@code catalog/professional-questions.json} 补入各科真题与讲解。
 */
@Component
public class SharedProfessionalKnowledgeInitializer implements ApplicationRunner {
  private static final JsonNode QUESTION_BANK = loadQuestionBank();
  private static final JsonNode BOOK_BANK = loadBookBank();
  private static final int SINGLE_CHOICE_SCORE = 2;
  private static final String PROFESSIONAL_SUBJECT = "professional";
  private static final String[] PAPER_VARIANTS = {"基础自测卷", "强化训练卷"};

  private final RecordRepository db;
  public SharedProfessionalKnowledgeInitializer(RecordRepository db) { this.db = db; }

  @Override @Transactional
  public void run(ApplicationArguments args) {
    JsonNode definitions = ProfessionalCategories.definitions();
    String edition = definitions.path("version").asText();
    for (JsonNode category : definitions.path("categories")) {
      String discipline = category.path("key").asText();
      int subjectOrder = 0;
      List<String> subjectNames = new ArrayList<>();
      List<List<String>> subjectQuestionVersions = new ArrayList<>();
      for (JsonNode subject : category.path("subjects")) {
        String key = discipline + ":" + subject.path("key").asText();
        String id = ProfessionalCategories.stableId(key);
        ArrayNode nodes = arr();
        ArrayNode chapters = arr();
        List<String> chapterIds = new ArrayList<>();
        List<List<String>> topicIds = new ArrayList<>();
        int chapterOrder = 0;
        for (JsonNode chapter : subject.path("chapters")) {
          String chapterName = chapter.path("name").asText();
          String root = ProfessionalCategories.stableId(key + ":chapter:" + chapterOrder);
          nodes.add(node(root, null, id, chapterName, 0, chapterOrder));
          chapters.add(obj("title", chapterName, "content", chapterSummary(chapter.path("topics"))));
          chapterIds.add(root);
          List<String> topics = new ArrayList<>();
          int topicOrder = 0;
          for (JsonNode topic : chapter.path("topics")) {
            String topicId = ProfessionalCategories.stableId(key + ":chapter:" + chapterOrder + ":topic:" + topicOrder);
            nodes.add(node(topicId, root, id, topic.asText(), 1, topicOrder++));
            topics.add(topicId);
          }
          topicIds.add(topics);
          chapterOrder++;
        }
        ArrayNode bookIds = seedBooks(key, chapters);
        createIfMissing("knowledge_trees", id, obj("subjectId", id, "name", subject.path("name").asText(), "examType", "professional",
            "edition", edition, "nodes", nodes, "sources", arr(), "scope", "discipline",
            "discipline", discipline, "curriculumVersion", edition));
        ensureSubject(id, obj("id", id, "name", subject.path("name").asText(),
            "discipline", discipline, "scope", "discipline", "curriculumVersion", edition,
            "order", subjectOrder++, "bookIds", bookIds), bookIds);
        subjectNames.add(subject.path("name").asText());
        subjectQuestionVersions.add(seedQuestions(key, id, chapterIds, topicIds));
      }
      seedPapers(category, discipline, subjectNames, subjectQuestionVersions);
    }
  }

  /** 按固定标识补入真题；知识点定位失败时跳过该题，避免写入悬空引用，并返回可用题目的版本标识。 */
  private List<String> seedQuestions(String key, String subjectId, List<String> chapterIds, List<List<String>> topicIds) {
    JsonNode specs = QUESTION_BANK.path("questions").path(key);
    List<String> versions = new ArrayList<>();
    int index = 0;
    for (JsonNode spec : specs) {
      String knowledgeId = resolveKnowledgeId(spec, chapterIds, topicIds);
      if (knowledgeId != null) {
        createIfMissing("questions", questionId(key, index), questionRecord(key, index, subjectId, knowledgeId, spec));
        versions.add(ProfessionalCategories.stableId(key + ":question:" + index + ":version"));
      }
      index++;
    }
    return versions;
  }

  /**
   * 为每个专业类别补入两套可直接开考的模拟卷。
   *
   * <p>同类专业共用知识体系，因此每份试卷抽取该类别全部科目；多科目类别按科目轮转抽题，
   * 避免整卷只落在第一门课程上。两套试卷使用题库中不同区段的题目，尽量不重复。
   */
  private void seedPapers(JsonNode category, String discipline, List<String> subjectNames,
      List<List<String>> questionVersions) {
    String course = subjectNames.size() == 1
        ? subjectNames.get(0)
        : category.path("label").asText() + "专业课综合";
    for (int variant = 0; variant < PAPER_VARIANTS.length; variant++) {
      String paperKey = discipline + ":paper:" + variant;
      List<String> picked = pickQuestions(questionVersions, variant * 10, 10);
      if (picked.size() < 10) continue;
      String id = ProfessionalCategories.stableId(paperKey);
      String versionId = ProfessionalCategories.stableId(paperKey + ":version");
      ArrayNode versions = arr();
      picked.forEach(versions::add);
      ObjectNode paper = obj(
          "id", id,
          "versionId", versionId,
          "title", course + " · " + PAPER_VARIANTS[variant] + "（平台自编）",
          "subject", PROFESSIONAL_SUBJECT,
          "discipline", discipline,
          "examType", "自编模拟卷",
          "year", 2027,
          "durationMinutes", 45,
          "maxScore", picked.size() * SINGLE_CHOICE_SCORE,
          "questionCount", picked.size(),
          "sources", arr());
      createIfMissing("papers", versionId, obj("paper", paper, "questionVersionIds", versions));
    }
  }

  /** 从各类别科目题库的同一区段按科目轮转取题，使各科题量与科目数尽量均衡。 */
  private List<String> pickQuestions(List<List<String>> pools, int start, int count) {
    List<String> picked = new ArrayList<>();
    for (int offset = 0; picked.size() < count; offset++) {
      boolean progressed = false;
      for (List<String> pool : pools) {
        if (picked.size() >= count) break;
        int index = start + offset;
        if (index < pool.size()) {
          picked.add(pool.get(index));
          progressed = true;
        }
      }
      if (!progressed) break;
    }
    return picked;
  }

  private String resolveKnowledgeId(JsonNode spec, List<String> chapterIds, List<List<String>> topicIds) {
    int chapter = spec.path("chapter").asInt(-1);
    int topic = spec.path("topic").asInt(-1);
    if (chapter < 0 || chapter >= topicIds.size()) return null;
    if (topic < 0) return chapterIds.get(chapter);
    List<String> topics = topicIds.get(chapter);
    return topic < topics.size() ? topics.get(topic) : null;
  }

  private ObjectNode questionRecord(String key, int index, String subjectId, String knowledgeId, JsonNode spec) {
    JsonNode explanation = spec.path("explanation");
    ObjectNode question = obj(
        "id", questionId(key, index),
        "versionId", ProfessionalCategories.stableId(key + ":question:" + index + ":version"),
        "subjectId", subjectId,
        "knowledgeId", knowledgeId,
        "knowledgeVersion", 1,
        "kind", "singleChoice",
        "stem", spec.path("stem").asText(),
        "options", spec.path("options").deepCopy(),
        "difficulty", spec.path("difficulty").asText("medium"),
        "maxScore", SINGLE_CHOICE_SCORE,
        "sources", arr());
    ObjectNode detail = obj(
        "kind", "explanation",
        "title", "真题详解",
        "summary", explanation.path("summary").asText(),
        "steps", explanation.path("steps").deepCopy(),
        "hints", arr(),
        "method", "考点定位与逐项排除",
        "sources", arr(),
        "modelVersion", "authored-local-v1");
    return obj(
        "question", question,
        "correctAnswer", obj("kind", "singleChoice", "optionId", spec.path("answer").asText()),
        "explanation", detail,
        "year", spec.path("year").asInt(0));
  }

  private String questionId(String key, int index) {
    return ProfessionalCategories.stableId(key + ":question:" + index);
  }

  private static JsonNode loadQuestionBank() {
    try (InputStream input = SharedProfessionalKnowledgeInitializer.class.getResourceAsStream("/catalog/professional-questions.json")) {
      if (input == null) throw new IllegalStateException("缺少专业课真题库");
      return MAPPER.readTree(input);
    } catch (java.io.IOException error) { throw new IllegalStateException("专业课真题库无法读取", error); }
  }

  private static JsonNode loadBookBank() {
    try (InputStream input = SharedProfessionalKnowledgeInitializer.class.getResourceAsStream("/catalog/professional-books.json")) {
      if (input == null) throw new IllegalStateException("缺少专业课参考书库");
      return MAPPER.readTree(input);
    } catch (java.io.IOException error) { throw new IllegalStateException("专业课参考书库无法读取", error); }
  }

  private String chapterSummary(JsonNode topics) {
    List<String> names = new ArrayList<>();
    for (JsonNode topic : topics) names.add(topic.asText());
    return String.join("、", names);
  }

  /** 按固定标识为学科登记参考书，并把书目标识汇总写入学科记录。 */
  private ArrayNode seedBooks(String key, ArrayNode chapters) {
    ArrayNode bookIds = arr();
    JsonNode specs = BOOK_BANK.path("books").path(key);
    int index = 0;
    for (JsonNode spec : specs) {
      String bookId = ProfessionalCategories.stableId(key + ":book:" + index);
      ArrayNode bookChapters = arr();
      int chapterIndex = 0;
      for (JsonNode chapter : chapters) {
        bookChapters.add(obj(
            "id", ProfessionalCategories.stableId(key + ":book:" + index + ":chapter:" + chapterIndex++),
            "title", chapter.path("title").asText(),
            "content", chapter.path("content").asText()));
      }
      createIfMissing("books", bookId, obj(
          "id", bookId,
          "title", spec.path("title").asText(),
          "edition", spec.path("edition").asText(""),
          "chapters", bookChapters,
          "sources", arr()));
      bookIds.add(bookId);
      index++;
    }
    return bookIds;
  }

  /** 新建学科或为已存在的共享学科补齐参考书关联，保留其原有书目。 */
  private void ensureSubject(String id, ObjectNode subject, ArrayNode bookIds) {
    var existing = db.find("subjects", id, "public");
    if (existing.isEmpty()) {
      try {
        db.create("subjects", id, "public", subject);
        return;
      } catch (DuplicateKeyException concurrentStartup) {
        existing = db.find("subjects", id, "public");
        if (existing.isEmpty()) return;
      }
    }
    ObjectNode current = existing.get();
    Set<String> known = new HashSet<>();
    ArrayNode merged = arr();
    for (JsonNode item : current.path("bookIds"))
      if (known.add(item.asText())) merged.add(item.asText());
    boolean changed = false;
    for (JsonNode item : bookIds)
      if (known.add(item.asText())) {
        merged.add(item.asText());
        changed = true;
      }
    if (!changed) return;
    current.set("bookIds", merged);
    try {
      db.replace("subjects", id, "public", current);
    } catch (RuntimeException concurrentSync) {
      // 多实例同时启动时，另一个实例可能已经完成同一份书目关联。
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