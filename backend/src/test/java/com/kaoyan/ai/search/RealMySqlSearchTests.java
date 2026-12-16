package com.kaoyan.ai.search;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import com.kaoyan.ai.common.util.Jsons;
import com.kaoyan.ai.infrastructure.search.*;
import com.kaoyan.ai.repository.search.GlobalSearchSource;
import com.kaoyan.ai.service.search.impl.SearchIndexServiceImpl;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 只访问新初始化的 13306 隔离实例和随机新库，不读取或修改默认业务库。 */
@EnabledIfEnvironmentVariable(named="SEARCH_REAL_MYSQL_PORT",matches="13306")
@EnabledIfEnvironmentVariable(named="SEARCH_REAL_ES_URL",matches="http://127\\.0\\.0\\.1:19200")
class RealMySqlSearchTests {
  @Test void actualMysqlMigrationAndTriggersPreserveArchiveAndTransactionRollback() {
    var db=new Database();db.seed();
    assertEquals(2,db.jdbc.queryForObject("SELECT COUNT(*) FROM program_search_outbox",Integer.class));
    assertEquals(6,db.jdbc.queryForObject("SELECT COUNT(*) FROM global_search_outbox",Integer.class));
    var source=new GlobalSearchSource(db.jdbc);
    var major=source.document(source.current("programs","major"));
    assertEquals("085404",major.programCode());assertTrue(major.content().contains("真实归档学院"));
    assertEquals("真实归档方向",ProgramSearchSource.current(db.jdbc,"major").path("researchDirection").asText());
    new TransactionTemplate(new DataSourceTransactionManager(db.ds)).execute(status->{db.insert("notices","rolled","{\"title\":\"回滚\"}");status.setRollbackOnly();return null;});
    assertEquals(6,db.jdbc.queryForObject("SELECT COUNT(*) FROM global_search_outbox",Integer.class));
    assertFalse(db.jdbc.queryForObject("SELECT LOCATE(CAST(? AS BINARY),CAST(? AS BINARY))>0",Boolean.class,"computer","Computer Science"));
    assertTrue(db.jdbc.queryForObject("SELECT LOCATE(CAST(? AS BINARY),CAST(? AS BINARY))>0",Boolean.class,"Computer","Computer Science"));
    for(String table:com.kaoyan.ai.converter.search.GlobalSearchConverter.TABLES) {
      String id="crud-"+table;String payload=table.equals("programs")?"{\"schoolName\":\"触发器测试学校\"}":"{}";
      db.insert(table,id,payload);db.jdbc.update("UPDATE "+table+" SET payload=? WHERE id=?",payload,id);db.jdbc.update("DELETE FROM "+table+" WHERE id=?",id);
      assertEquals(3,db.jdbc.queryForObject("SELECT COUNT(*) FROM global_search_outbox WHERE source_table=? AND biz_id=?",Integer.class,table,id));
    }
    System.out.println("REAL_MYSQL_TRIGGER_ARCHIVE_ROLLBACK_CASE PASS database="+db.name);
  }
  @Test void mysqlSnapshotCatchesChangesAndFinalBarrierBlocksWriterUntilAliasSwitch() throws Exception {
    var db=new Database();db.seed();
    var properties=new ElasticsearchProperties();properties.setUrl(System.getenv("SEARCH_REAL_ES_URL"));properties.setUsername("");
    var client=spy(new ElasticsearchHttpGateway(properties));
    var props=new GlobalSearchProperties();props.setEnabled(true);props.setSyncEnabled(true);props.setIndexAlias("global_mysql_it_"+UUID.randomUUID().toString().replace("-",""));
    var beans=new StaticListableBeanFactory(Map.of("client",client));
    var gateway=spy(new GlobalSearchGateway(beans.getBeanProvider(ElasticsearchHttpGateway.class),props));
    var source=new GlobalSearchSource(db.jdbc);
    var indexes=new SearchIndexServiceImpl(db.jdbc,db.ds,new TransactionTemplate(new DataSourceTransactionManager(db.ds)),source,gateway,props);
    var changed=new AtomicBoolean(false);
    doAnswer(call->{
      Object result=call.callRealMethod();
      if(changed.compareAndSet(false,true)) db.updateMajor("快照期间修改");
      return result;
    }).when(client).bulk(anyString(),anyList(),anyList());
    var verificationStarted=new AtomicBoolean(false);var writer=new AtomicReference<CompletableFuture<Void>>();
    var writerAttempted=new CountDownLatch(1);
    doAnswer(call->{
      if(verificationStarted.compareAndSet(false,true)) {
        writer.set(CompletableFuture.runAsync(()->{writerAttempted.countDown();db.updateMajor("切换后写入");}));
        assertTrue(writerAttempted.await(3,TimeUnit.SECONDS));Thread.sleep(150);
        assertFalse(writer.get().isDone(),"写入必须等待最终校验/切换屏障");
      }
      return call.callRealMethod();
    }).when(gateway).verify(anyString(),anyList());
    var built=indexes.rebuild();writer.get().get(5,TimeUnit.SECONDS);
    assertTrue(built.path("caughtUpWatermark").asLong()>built.path("snapshotWatermark").asLong());
    assertTrue(db.jdbc.queryForObject("SELECT COUNT(*) FROM global_search_outbox WHERE status='PENDING'",Integer.class)>0);
    indexes.relay();client.refresh(props.getIndexAlias());
    String pit=gateway.openPit();
    try {
      var hits=gateway.search("切换后写入",List.of(com.kaoyan.ai.model.search.enums.SearchBizType.MAJOR),20,pit,null);
      assertEquals(1,hits.path("hits").path("total").path("value").asInt());
    } finally {gateway.closePit(pit);}
    verify(client,never()).deleteIndex(anyString());
    System.out.println("REAL_MYSQL_SNAPSHOT_BARRIER_ALIAS_SYNC PASS database="+db.name+" index="+built.path("index").asText());
  }
  private static final class Database {
    final String name="search_it_"+UUID.randomUUID().toString().replace("-","");
    final String root="jdbc:mysql://127.0.0.1:13306/";
    final String query="?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC";
    final DriverManagerDataSource ds;
    final JdbcTemplate jdbc;
    Database() {
      var server=new JdbcTemplate(new DriverManagerDataSource(root+query,"root",""));
      server.execute("CREATE DATABASE "+name+" CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci");
      ds=new DriverManagerDataSource(root+name+query,"root","");jdbc=new JdbcTemplate(ds);
      for(String table:com.kaoyan.ai.converter.search.GlobalSearchConverter.TABLES) {
        jdbc.execute("CREATE TABLE "+table+"(id VARCHAR(160) PRIMARY KEY,owner_id VARCHAR(64),payload LONGTEXT,updated_at TIMESTAMP(3) DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3)"+(table.equals("programs")?",catalog_school VARCHAR(512) GENERATED ALWAYS AS (JSON_UNQUOTE(JSON_EXTRACT(payload,'$.schoolName'))) STORED":"")+") ENGINE=InnoDB");
      }
      jdbc.execute("CREATE TABLE program_catalog_archive(program_id VARCHAR(160) PRIMARY KEY,original_payload LONGTEXT) ENGINE=InnoDB");
      jdbc.execute("CREATE TABLE program_search_sync_state(id INT PRIMARY KEY,maintenance INT NOT NULL DEFAULT 0) ENGINE=InnoDB");
      jdbc.update("INSERT INTO program_search_sync_state VALUES(1,0)");
      jdbc.execute("CREATE TABLE program_search_outbox(id BIGINT AUTO_INCREMENT PRIMARY KEY,program_id VARCHAR(160),status VARCHAR(16) DEFAULT 'PENDING',attempts INT DEFAULT 0,next_attempt_at TIMESTAMP(3) DEFAULT CURRENT_TIMESTAMP(3),last_error VARCHAR(500),created_at TIMESTAMP(3) DEFAULT CURRENT_TIMESTAMP(3)) ENGINE=InnoDB");
      Flyway.configure().dataSource(ds).locations("classpath:db/migration/mysql").baselineOnMigrate(true).baselineVersion("32").target("33").load().migrate();
    }
    void insert(String table,String id,String payload) {jdbc.update("INSERT INTO "+table+"(id,owner_id,payload) VALUES (?,'public',?)",id,payload);}
    void updateMajor(String name) {jdbc.update("UPDATE programs SET payload=? WHERE id='major'",Jsons.obj("schoolName","北京大学","programName",name,"major",name,"year",2026).toString());}
    void seed() {
      insert("programs","major","{\"schoolName\":\"北京大学\",\"programName\":\"计算机科学与技术\",\"major\":\"计算机科学与技术\",\"year\":\"2026\"}");
      jdbc.update("INSERT INTO program_catalog_archive VALUES ('major',?)","{\"department\":\"真实归档学院\",\"directions\":\"真实归档方向\",\"majorCode\":\"085404\"}");
      insert("questions","question","{\"question\":{\"stem\":\"人工智能题目\"}}");
      insert("subjects","course","{\"name\":\"人工智能课程\"}");
      insert("knowledge_trees","tree","{\"name\":\"知识体系\",\"nodes\":[]}");
      insert("notices","article","{\"title\":\"人工智能文章\"}");
    }
  }
}
