package com.kaoyan.ai.search;

import com.kaoyan.ai.common.util.Jsons;
import com.kaoyan.ai.repository.search.GlobalSearchSource;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.core.io.ClassPathResource;

public final class SearchDatabase {
  public final DriverManagerDataSource ds=new DriverManagerDataSource("jdbc:h2:mem:global-"+UUID.randomUUID()+";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=3000","sa","");
  public final JdbcTemplate jdbc=new JdbcTemplate(ds);
  public final GlobalSearchSource source=new GlobalSearchSource(jdbc);
  public SearchDatabase() throws Exception {
    for(String table:com.kaoyan.ai.converter.search.GlobalSearchConverter.TABLES)
      jdbc.execute("CREATE TABLE "+table+"(id VARCHAR(160) PRIMARY KEY,owner_id VARCHAR(64),payload LONGTEXT,updated_at TIMESTAMP(3) DEFAULT CURRENT_TIMESTAMP(3))");
    jdbc.execute("CREATE TABLE program_catalog_archive(program_id VARCHAR(160) PRIMARY KEY,original_payload LONGTEXT)");
    jdbc.execute("CREATE TABLE program_search_sync_state(id INT PRIMARY KEY,maintenance INT)");
    jdbc.update("INSERT INTO program_search_sync_state VALUES(1,0)");
    jdbc.execute("CREATE TABLE program_search_outbox(id BIGINT AUTO_INCREMENT PRIMARY KEY,program_id VARCHAR(160),status VARCHAR(16) DEFAULT 'PENDING',attempts INT DEFAULT 0,next_attempt_at TIMESTAMP(3) DEFAULT CURRENT_TIMESTAMP(3),last_error VARCHAR(500),created_at TIMESTAMP(3) DEFAULT CURRENT_TIMESTAMP(3))");
    try(var connection=ds.getConnection()) {ScriptUtils.executeSqlScript(connection,new ClassPathResource("db/migration/h2/V33__global_search.sql"));}
  }
  public void insert(String table,String id,String owner,String payload) {jdbc.update("INSERT INTO "+table+"(id,owner_id,payload) VALUES(?,?,?)",id,owner,payload);}
  public void seed() {
    insert("programs","major","public","{\"id\":\"major\",\"schoolName\":\"北京大学\",\"programName\":\"计算机科学与技术\",\"major\":\"计算机科学与技术\",\"year\":\"2026\"}");
    insert("questions","question","public","{\"question\":{\"id\":\"question\",\"stem\":\"人工智能算法题目\",\"subjectId\":\"course\"},\"correctAnswer\":\"SECRET\"}");
    insert("subjects","course","public","{\"id\":\"course\",\"name\":\"人工智能课程\"}");
    insert("knowledge_trees","math:math1:2027","public","{\"name\":\"高等数学\",\"nodes\":[{\"name\":\"极限\"}]}");
    insert("notices","article","public","{\"id\":\"article\",\"title\":\"人工智能招生文章\",\"content\":\"真实通知正文\"}");
    source.registerSchool("北京大学");
  }
}
