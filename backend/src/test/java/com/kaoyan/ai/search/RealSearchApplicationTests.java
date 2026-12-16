package com.kaoyan.ai.search;

import static org.junit.jupiter.api.Assertions.*;
import com.kaoyan.ai.repository.record.RecordRepository;
import com.kaoyan.ai.service.search.SearchIndexService;
import com.kaoyan.ai.common.util.Jsons;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/** 独立内存库、真实 Spring Security/HTTP/ES 和浏览器；仅在隔离 ES 环境显式启用。 */
@EnabledIfEnvironmentVariable(named="SEARCH_REAL_ES_URL",matches="http://127\\.0\\.0\\.1:19200")
@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,properties={
  "spring.datasource.url=jdbc:h2:mem:global-real-app;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
  "spring.datasource.driver-class-name=org.h2.Driver","spring.datasource.username=sa","spring.datasource.password=",
  "spring.flyway.locations=classpath:db/migration/h2,classpath:com/kaoyan/ai/persistence/migration","app.seed-local=true","app.local-student-password=Local-Search-123456",
  "app.mq.enabled=false","app.analytics.rabbit.enabled=false","app.learning.kafka.enabled=false","app.cache.redis-enabled=false",
  "app.global-search.enabled=true","app.global-search.sync-enabled=true","app.elasticsearch.enabled=true",
  "app.elasticsearch.url=http://127.0.0.1:19200","app.elasticsearch.username=","app.elasticsearch.password=",
  "app.elasticsearch.sync.enabled=false","app.elasticsearch.rebuild-on-startup=false","ai.kt.enabled=false",
  "app.cors.allowed-origins=http://127.0.0.1:5207","app.files-directory=./target/search-real-files",
  "app.jwt.secret=",
  "spring.kafka.listener.auto-startup=false"
})
class RealSearchApplicationTests {
  private static final String ALIAS="global_app_it_"+UUID.randomUUID().toString().replace("-","");
  @LocalServerPort int port;
  @Autowired RecordRepository records;
  @Autowired JdbcTemplate jdbc;
  @Autowired SearchIndexService indexes;
  @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) {
    registry.add("app.global-search.index-alias",()->ALIAS);
  }
  @Test void browserSearchAndFiveDetailsUseActualAuthenticatedBackend() throws Exception {
    String q="f1000000-0000-4000-8000-000000000001",c="f1000000-0000-4000-8000-000000000002",a="f1000000-0000-4000-8000-000000000003",m="f1000000-0000-4000-8000-000000000004";
    records.create("questions",q,"public",Jsons.obj("question",Jsons.obj("id",q,"stem","北京大学人工智能全链路题目","subjectId",c,"kind","singleChoice","difficulty","medium","options",Jsons.arr().add(Jsons.obj("id","A","text","数据库真实选项"))),"correctAnswer","SECRET_ONLY_FOR_GRADING"));
    records.create("subjects",c,"public",Jsons.obj("id",c,"name","北京大学人工智能全链路课程","description","数据库全链路课程正文"));
    records.create("notices",a,"public",Jsons.obj("id",a,"title","北京大学全链路通知","content","数据库全链路文章正文","year",2026));
    records.create("programs",m,"public",Jsons.obj("id",m,"schoolName","北京大学","programName","人工智能全链路专业","major","人工智能","year",2026,"region","北京","scoreLine",null,"enrollment",10));
    jdbc.update("INSERT INTO program_catalog_archive(program_id,original_payload) VALUES (?,?)",m,"{\"department\":\"数据库全链路学院\",\"directions\":\"数据库全链路方向\",\"majorCode\":\"085404\"}");
    assertTrue(indexes.rebuild().path("documents").asLong()>=5);
    Path script=Path.of("..","frontend","scripts","verify-global-search-real.mjs").toAbsolutePath().normalize();
    var process=new ProcessBuilder("node",script.toString(),Integer.toString(port)).redirectErrorStream(true).start();
    var reader=java.util.concurrent.Executors.newSingleThreadExecutor();
    var output=reader.submit(()->new String(process.getInputStream().readAllBytes(),java.nio.charset.StandardCharsets.UTF_8));
    try {
      boolean finished=process.waitFor(120,TimeUnit.SECONDS);
      if(!finished) process.destroyForcibly();
      assertTrue(finished,"浏览器验收超时");String result=output.get(5,TimeUnit.SECONDS);System.out.println(result);
      assertEquals(0,process.exitValue(),result);
    } finally {reader.shutdownNow();}
  }
}
