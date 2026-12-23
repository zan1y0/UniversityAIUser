package com.kaoyan.ai.service.catalog;

import static com.kaoyan.ai.common.util.Jsons.*;
import static org.junit.jupiter.api.Assertions.*;
import com.kaoyan.ai.common.exception.ApiException;
import com.kaoyan.ai.infrastructure.bootstrap.SharedProfessionalKnowledgeInitializer;
import com.kaoyan.ai.mapper.record.AggregateMapper;
import com.kaoyan.ai.repository.record.RecordRepository;
import com.kaoyan.ai.service.catalog.impl.CatalogServiceImpl;
import com.kaoyan.ai.service.dispatch.DomainContext;
import com.kaoyan.ai.service.practice.impl.PracticeServiceImpl;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.apache.ibatis.session.SqlSession;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.springframework.core.io.ClassPathResource;

/** 真实文件数据库验证：共享目录有数据、节点关联有效、重启幂等、维护内容与报考目标不被覆盖。 */
class SharedProfessionalKnowledgeTests {
  @TempDir Path directory;
  /** 科目总数以维护源为准，新增课程不需要再改断言。 */
  private int declaredSubjects() {
    int total = 0;
    for (var category : ProfessionalCategories.definitions().path("categories"))
      total += category.path("subjects").size();
    return total;
  }
  private JdbcDataSource source() {
    var source = new JdbcDataSource();
    source.setURL("jdbc:h2:file:" + directory.resolve("shared").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE");
    return source;
  }
  private SqlSession session(JdbcDataSource source) throws Exception {
    var factory = new SqlSessionFactoryBean();
    factory.setDataSource(source);
    factory.setMapperLocations(new ClassPathResource("mapper/record/AggregateMapper.xml"));
    return factory.getObject().openSession(true);
  }
  private RecordRepository repository(SqlSession session) {
    return new RecordRepository(session.getMapper(AggregateMapper.class), null);
  }
  private void shutdown(JdbcDataSource source) throws Exception {
    try (var c = source.getConnection(); var s = c.createStatement()) { s.execute("SHUTDOWN"); }
  }

  private void createTables(JdbcDataSource source) throws Exception {
    try (var c = source.getConnection(); var s = c.createStatement()) {
      for (String table : new String[] {
          "subjects", "knowledge_trees", "profiles", "questions", "programs", "practice_sessions", "books", "papers"})
        s.execute("CREATE TABLE " + table + " (id VARCHAR(100) PRIMARY KEY, owner_id VARCHAR(100), version INT, payload CLOB, created_at TIMESTAMP, updated_at TIMESTAMP)");
    }
  }

  @Test void sharedCatalogPersistsAndRestartDoesNotOverwriteDataOrTarget() throws Exception {
    var first = source();
    createTables(first);
    String subjectId = ProfessionalCategories.stableId("computer:data-structures");
    try (var session = session(first)) {
      var db = repository(session);
      db.create("profiles", "student", "student", obj("targetProgramId", "my-school-program", "version", 1));
      var initializer = new SharedProfessionalKnowledgeInitializer(db);
      initializer.run(null);
      assertEquals(declaredSubjects(), db.list("subjects", "public").size());
      assertEquals(declaredSubjects(), db.list("knowledge_trees", "public").size());
      var papers = db.list("papers", "public");
      for (var category : ProfessionalCategories.definitions().path("categories")) {
        String discipline = category.path("key").asText();
        var categoryPapers = papers.stream()
            .filter(x -> x.path("paper").path("discipline").asText().equals(discipline))
            .toList();
        assertEquals(2, categoryPapers.size(), discipline);
        for (var paper : categoryPapers) {
          assertEquals("professional", paper.path("paper").path("subject").asText());
          assertEquals(10, paper.path("questionVersionIds").size(), discipline);
        }
      }
      var service = new CatalogServiceImpl(db, null, null);
      for (var category : ProfessionalCategories.definitions().path("categories")) {
        String discipline = category.path("key").asText();
        var subjects = service.execute("op031", new DomainContext("student", Map.of(), obj("discipline", discipline), obj())).path("items");
        assertFalse(subjects.isEmpty(), discipline);
        for (var subject : subjects) {
          assertFalse(subject.has("programId"));
          assertFalse(subject.has("year"));
          assertFalse(subject.path("bookIds").isEmpty(), discipline);
          assertFalse(subject.path("books").isEmpty(), discipline);
          var tree = service.subject(subject.path("id").asText());
          assertFalse(tree.has("year"));
          assertTrue(tree.path("nodes").size() > 3);
          var ids = new HashSet<String>();
          tree.path("nodes").forEach(n -> assertTrue(ids.add(n.path("id").asText())));
          tree.path("nodes").forEach(n -> {
            assertEquals(subject.path("id").asText(), n.path("subjectId").asText());
            if (!n.path("parentId").isNull()) assertTrue(ids.contains(n.path("parentId").asText()));
          });
        }
      }
      var tree = db.publicGet("knowledge_trees", subjectId);
      ((com.fasterxml.jackson.databind.node.ObjectNode) tree.path("nodes").get(0)).put("name", "维护后的章节");
      db.update("knowledge_trees", subjectId, "public", tree, 1);
      initializer.run(null);
      assertEquals("维护后的章节", db.publicGet("knowledge_trees", subjectId).path("nodes").get(0).path("name").asText());
    }
    shutdown(first);
    var second = source();
    try (var session = session(second)) {
      var db = repository(session);
      new SharedProfessionalKnowledgeInitializer(db).run(null);
      assertEquals(declaredSubjects(), db.list("subjects", "public").size());
      assertEquals(ProfessionalCategories.definitions().path("categories").size() * 2, db.list("papers", "public").size());
      assertEquals("维护后的章节", db.publicGet("knowledge_trees", subjectId).path("nodes").get(0).path("name").asText());
      assertEquals("my-school-program", db.get("profiles", "student", "student").path("targetProgramId").asText());
    }
    shutdown(second);
  }

  @Test void professionalPracticeFollowsProfileTargetAndUsesOnlyCurrent408Subjects() throws Exception {
    var source = source();
    createTables(source);
    try (var session = session(source)) {
      var db = repository(session);
      db.create("programs", "software-program", "public", obj("id", "software-program", "major", "软件工程"));
      db.create("programs", "medicine-program", "public", obj("id", "medicine-program", "major", "临床医学"));
      db.create("profiles", "student", "student", obj("targetProgramId", "software-program"));
      db.create("profiles", "doctor", "doctor", obj("targetProgramId", "medicine-program"));
      db.create("profiles", "unset", "unset", obj());
      new SharedProfessionalKnowledgeInitializer(db).run(null);
      var catalog = new CatalogServiceImpl(db, null, null);
      var practice = new PracticeServiceImpl(db, catalog, null, null, null, null);
      var input = obj("type", "professional", "subjectId", java.util.UUID.randomUUID().toString(),
          "knowledgeId", null, "difficulty", "medium");
      var computer = practice.execute("op043", new DomainContext("student", Map.of(), obj(), input));
      assertEquals("professional", computer.path("type").asText());
      assertEquals(20, computer.path("questions").size());
      Set<String> computerSubjects = ProfessionalCategories.subjectIds("computer");
      assertEquals(4, catalog.disciplineSubjects("computer").size());
      for (var question : computer.path("questions"))
        assertTrue(computerSubjects.contains(question.path("subjectId").asText()));
      var medicine = practice.execute("op043", new DomainContext("doctor", Map.of(), obj(), input));
      Set<String> medicineSubjects = ProfessionalCategories.subjectIds("clinicalMedicine");
      for (var question : medicine.path("questions"))
        assertTrue(medicineSubjects.contains(question.path("subjectId").asText()));
      assertThrows(ApiException.class,
          () -> practice.execute("op043", new DomainContext("unset", Map.of(), obj(), input)));
    }
    shutdown(source);
  }
}
