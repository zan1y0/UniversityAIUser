package com.kaoyan.ai.service.search.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.kaoyan.ai.common.util.Jsons;
import com.kaoyan.ai.converter.search.GlobalSearchConverter;
import com.kaoyan.ai.infrastructure.search.*;
import com.kaoyan.ai.model.search.dto.GlobalSearchDocument;
import com.kaoyan.ai.repository.search.GlobalSearchSource;
import com.kaoyan.ai.service.search.SearchIndexService;
import java.sql.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.locks.ReentrantLock;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** 快照导入 + 事务触发器写入屏障 + 水位追平 + 逐文档验证；不删除任何物理索引。 */
//建立和维护 ES 索引，让 ES 中的数据跟数据库保持一致
@Service
public class SearchIndexServiceImpl implements SearchIndexService {
  private static final Logger log=LoggerFactory.getLogger(SearchIndexServiceImpl.class);
  private static final ReentrantLock LOCAL_LOCK=new ReentrantLock();
  private final JdbcTemplate jdbc;
  private final DataSource dataSource;
  private final TransactionTemplate transactions;
  private final GlobalSearchSource source;
  private final GlobalSearchGateway gateway;
  private final GlobalSearchProperties props;
  public SearchIndexServiceImpl(JdbcTemplate jdbc,DataSource dataSource,TransactionTemplate transactions,
      GlobalSearchSource source,GlobalSearchGateway gateway,GlobalSearchProperties props) {
    this.jdbc=jdbc;this.dataSource=dataSource;this.transactions=transactions;
    this.source=source;this.gateway=gateway;this.props=props;
  }
  @Override public int relay() {
    if(!props.isEnabled() || !props.isSyncEnabled()) return 0;
    if(!gateway.aliasReady()) return 0; // 初始化前保持 PENDING，不自动创建物理索引，也不消耗事件重试次数。
    int count=0;
    for(int n=0;n<100;n++) {
      Integer processed=transactions.execute(status -> {
        Integer maintenance=jdbc.queryForObject("SELECT maintenance FROM global_search_state WHERE id=1 FOR UPDATE",Integer.class);
        if(maintenance==null || maintenance!=0) return 0;
        ////实际读取事件
        var events=jdbc.queryForList("SELECT * FROM global_search_outbox WHERE status='PENDING' AND next_attempt_at<=CURRENT_TIMESTAMP(3) ORDER BY id LIMIT 1 FOR UPDATE");
        if(events.isEmpty()) return 0;
        var event=events.get(0);long id=((Number)event.get("id")).longValue();
        try {
          apply(event,props.getIndexAlias());
          //// 成功标记，ES 同步成功后，标记事件完成并清除错误
          jdbc.update("UPDATE global_search_outbox SET status='DONE',last_error=NULL WHERE id=?",id);
        } catch(RuntimeException error) {
          //// 从这里开始处理失败重试，捕获异常，增加次数，保存错误和下次重试时间
          int attempt=((Number)event.get("attempts")).intValue()+1;
          String message=Objects.toString(error.getMessage(),error.getClass().getSimpleName());
          if(message.length()>480) message=message.substring(0,480);
          jdbc.update("UPDATE global_search_outbox SET status=?,attempts=?,next_attempt_at=TIMESTAMPADD(SECOND,?,CURRENT_TIMESTAMP(3)),last_error=? WHERE id=?",
            //失败时会记录错误、增加尝试次数，并设置下次执行时间
              attempt>=10?"FAILED":"PENDING",attempt,Math.min(60,1<<Math.min(6,attempt)),message,id);
          if(attempt>=10) log.error("GLOBAL_SEARCH_SYNC_FAILED id={} reason={}",id,message);
          else log.warn("全局搜索事件等待重试 id={} reason={}",id,message);
        }
        return 1;
      });
      if(processed==null || processed==0) break;
      count+=processed;
    }
    return count;
  }
  @Override public void recover() {
    if(!props.isEnabled() || !props.isSyncEnabled() || !LOCAL_LOCK.tryLock()) return;
    try(Connection connection=dataSource.getConnection()) {
      boolean mysql=connection.getMetaData().getDatabaseProductName().equals("MySQL");
      if(mysql && !advisory(connection,"GET_LOCK")) return;
      try {jdbc.update("UPDATE global_search_state SET maintenance=0 WHERE id=1 AND maintenance<>0");}
      finally {if(mysql) advisory(connection,"RELEASE_LOCK");}
    } catch(SQLException error) {throw new IllegalStateException("恢复搜索维护状态失败",error);}
    finally {LOCAL_LOCK.unlock();}
  }
  private void apply(Map<String,Object> event,String index) {
    String table=event.get("source_table").toString(), id=event.get("biz_id").toString();
    if(table.equals("schools")) {
      updateSchool(source.schoolName(id),index); return;
    }
    if(!GlobalSearchConverter.TABLES.contains(table)) throw new IllegalArgumentException("非法事件来源表");
    /*
    * 根据数据库最新状态更新 ES
    * 这里会重新查询数据库，而不是直接采用事件发生时的旧内容。
- 数据仍存在、公开且已发布：转换为搜索文档，写入 ES。
- 数据已删除或不再允许展示：删除对应 ES 文档。
- 专业发生变化：还会更新相关学校的聚合文档。
* 最终通过ElasticsearchHttpGateway.bulk() 向 Docker 中的 ES 发送请求
    * */
    var row=source.current(table,id);
    GlobalSearchDocument document=source.document(row);
    String type=switch(table) {case "questions"->"QUESTION";case "notices"->"ARTICLE";case "programs"->"MAJOR";default->"COURSE";};
    String documentId=type+":"+table+":"+id;
    gateway.client().bulk(index,document==null?List.of():List.of(new ProgramSearchGateway.ProgramDocument(document.id(),document.json())),document==null?List.of(documentId):List.of());
    if(table.equals("programs")) {
      var names=new LinkedHashSet<String>();
      if(event.get("old_school")!=null) names.add(event.get("old_school").toString());
      if(row!=null) names.add(row.payload().path("schoolName").asText());
      for(String name:names) if(!name.isBlank()) updateSchool(name,index);
    }
  }
  private void updateSchool(String name,String index) {
    source.registerSchool(name);
    var document=source.school(name);
    String id="SCHOOL:schools:"+GlobalSearchConverter.schoolId(name);
    gateway.client().bulk(index,document==null?List.of():List.of(new ProgramSearchGateway.ProgramDocument(id,document.json())),document==null?List.of(id):List.of());
  }
  @Override public int replay(long id) {
    return jdbc.update("UPDATE global_search_outbox SET status='PENDING',attempts=0,next_attempt_at=CURRENT_TIMESTAMP(3),last_error=NULL WHERE id=? AND status='FAILED'",id);
  }
  @Override public ObjectNode status() {
    return Jsons.obj("events",jdbc.queryForList("SELECT status,COUNT(*) AS total FROM global_search_outbox GROUP BY status"),
        "oldestPending",jdbc.queryForList("SELECT MIN(created_at) AS oldest FROM global_search_outbox WHERE status='PENDING'"));
  }

  //定期对账补偿遗漏
  //它只补偿实际差异，不把全部数据重新同步一遍
  @Override public int reconcile() {
    if(!props.isEnabled() || !props.isSyncEnabled()) return 0;
    if(!gateway.aliasReady()) return 0;
    // 流式读取、分批 _mget 比较内容；只将真实差异入队，避免每六小时重放整个目录。
    int[] count={0};
    var expectedIds=new HashSet<String>();
    try(Connection connection=dataSource.getConnection()) {
      visit(connection,docs -> {
        docs.forEach(doc -> expectedIds.add(doc.id()));
        for(var changed:gateway.differences(props.getIndexAlias(),docs)) {
          var document=changed.document();
          count[0]+=enqueue(document.path("sourceTable").asText(),document.path("bizId").asText());
        }
      });
    } catch(SQLException error) {throw new IllegalStateException("读取对账数据失败",error);}
    String pit=gateway.openPit();
    try {
      JsonNode after=null;
      while(true) {
        var body=Jsons.obj("size",500,"track_total_hits",true,"pit",Jsons.obj("id",pit,"keep_alive","2m"),"query",Jsons.obj("match_all",Jsons.obj()),"sort",List.of(Jsons.obj("id","asc")),"_source",List.of("id","sourceTable","bizId"));
        if(after!=null) body.set("search_after",after);
        var response=gateway.scan(body);
        SearchResponseValidator.hits(response);
        pit=response.path("pit_id").asText(pit);
        JsonNode hits=response.path("hits").path("hits");
        if(hits.isEmpty()) break;
        for(JsonNode hit:hits) {
          var doc=hit.path("_source");
          if(!hit.path("_id").asText().equals(doc.path("id").asText())) throw new SearchUnavailableException("对账文档标识不一致");
          if(!expectedIds.contains(doc.path("id").asText()))
            count[0]+=enqueue(doc.path("sourceTable").asText(),doc.path("bizId").asText());
        }
        after=hits.get(hits.size()-1).path("sort");
        if(!after.isArray() || after.isEmpty()) throw new SearchUnavailableException("对账缺少排序游标");
      }
    } finally {gateway.closePit(pit);}
    return count[0];
  }
  private int enqueue(String table,String id) {
    if(!GlobalSearchConverter.TABLES.contains(table) && !table.equals("schools")) throw new IllegalArgumentException("非法索引来源");
    return jdbc.update("INSERT INTO global_search_outbox(source_table,biz_id) SELECT ?,? WHERE NOT EXISTS (SELECT 1 FROM global_search_outbox WHERE source_table=? AND biz_id=? AND status='PENDING')",table,id,table,id);
  }
  @Override public ObjectNode rebuild() {
    gateway.client();
    if(!LOCAL_LOCK.tryLock()) throw new IllegalStateException("已有搜索重建在运行");
    try(Connection lock=dataSource.getConnection()) {
      boolean mysql=lock.getMetaData().getDatabaseProductName().equals("MySQL");
      if(mysql && !advisory(lock,"GET_LOCK")) throw new IllegalStateException("已有其他实例正在重建");
      String index=props.getIndexAlias()+"-v"+Instant.now().toEpochMilli()+"-"+UUID.randomUUID().toString().substring(0,8);
      long[] snapshotWatermark={0};
      try {
        jdbc.update("UPDATE global_search_state SET maintenance=1 WHERE id=1");
        gateway.createIndex(index);
        try(Connection snapshot=dataSource.getConnection()) {
          snapshot.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);snapshot.setAutoCommit(false);
          snapshotWatermark[0]=watermark(snapshot);
          visit(snapshot,docs -> gateway.client().bulk(index,docs,List.of()));
          snapshot.commit();
        }
        // 两个屏障按与触发器相同顺序获取。持锁期间五类业务变更必须等待，追平与切换无写入缝隙。
        ObjectNode result=transactions.execute(transaction -> {
          jdbc.queryForObject("SELECT maintenance FROM program_search_sync_state WHERE id=1 FOR UPDATE",Integer.class);
          jdbc.queryForObject("SELECT maintenance FROM global_search_state WHERE id=1 FOR UPDATE",Integer.class);
          Long finalWatermark=jdbc.queryForObject("SELECT COALESCE(MAX(id),0) FROM global_search_outbox",Long.class);
          for(var event:jdbc.queryForList("SELECT * FROM global_search_outbox WHERE status IN ('PENDING','FAILED') AND id<=? ORDER BY id",finalWatermark)) apply(event,index);
          gateway.client().refresh(index);
          long expected;
          Connection current=org.springframework.jdbc.datasource.DataSourceUtils.getConnection(dataSource);
          try {expected=visit(current,docs -> gateway.verify(index,docs));}
          catch(SQLException error) {throw new IllegalStateException(error);}
          if(gateway.client().count(index)!=expected) throw new SearchUnavailableException("全局索引数量校验失败");
          try {gateway.client().swapAlias(props.getIndexAlias(),index);}
          catch(RuntimeException uncertain) {if(!gateway.client().aliasPointsTo(props.getIndexAlias(),index)) throw uncertain;}
          jdbc.update("UPDATE global_search_outbox SET status='DONE',last_error=NULL WHERE status IN ('PENDING','FAILED') AND id<=?",finalWatermark);
          return Jsons.obj("index",index,"documents",expected,"snapshotWatermark",snapshotWatermark[0],"caughtUpWatermark",finalWatermark);
        });
        return result;
      } finally {
        try {jdbc.update("UPDATE global_search_state SET maintenance=0 WHERE id=1");}
        finally {if(mysql) advisory(lock,"RELEASE_LOCK");}
        // 失败时保留新索引供核查，绝不猜测别名状态后删除索引。
      }
    } catch(SQLException error) {throw new IllegalStateException("全局索引重建数据库失败",error);}
    finally {LOCAL_LOCK.unlock();}
  }
  private long visit(Connection connection,java.util.function.Consumer<List<ProgramSearchGateway.ProgramDocument>> consume) throws SQLException {
    var schools=new TreeMap<String,GlobalSearchDocument>();
    var batch=new ArrayList<ProgramSearchGateway.ProgramDocument>();
    long[] count={0};
    for(String table:new TreeSet<>(GlobalSearchConverter.TABLES)) source.scan(connection,table,row -> {
      var doc=source.document(row);if(doc==null) return;
      batch.add(new ProgramSearchGateway.ProgramDocument(doc.id(),doc.json()));count[0]++;
      if(table.equals("programs")) {
        String name=row.payload().path("schoolName").asText();
        var school=GlobalSearchConverter.school(name,name,row.updatedAt());
        schools.merge(name,school,(a,b)->a.updatedAt().compareTo(b.updatedAt())>=0?a:b);
      }
      if(batch.size()>=500) {consume.accept(List.copyOf(batch));batch.clear();}
    });
    for(var entry:schools.entrySet()) {
      source.registerSchool(entry.getKey());
      var doc=entry.getValue();batch.add(new ProgramSearchGateway.ProgramDocument(doc.id(),doc.json()));count[0]++;
      if(batch.size()>=500) {consume.accept(List.copyOf(batch));batch.clear();}
    }
    if(!batch.isEmpty()) consume.accept(List.copyOf(batch));
    return count[0];
  }
  private static long watermark(Connection connection) throws SQLException {
    try(var statement=connection.createStatement();var rows=statement.executeQuery("SELECT COALESCE(MAX(id),0) FROM global_search_outbox")) {rows.next();return rows.getLong(1);}
  }
  private static boolean advisory(Connection connection,String function) throws SQLException {
    try(var statement=connection.prepareStatement("SELECT "+function+"('global_search_rebuild'"+(function.equals("GET_LOCK")?",0)":")"));var rows=statement.executeQuery()) {return rows.next() && rows.getInt(1)==1;}
  }
}
