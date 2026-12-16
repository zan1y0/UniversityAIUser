package com.kaoyan.ai.infrastructure.search;

import java.sql.*;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.transaction.support.TransactionTemplate;

/** 旧院校索引的快照重建；V33 触发器写屏障保证最终追平、验证与切换期间不插入新业务变更。 */
public final class ProgramSearchSnapshot {
  private final JdbcTemplate jdbc;
  private final DataSource dataSource;
  public ProgramSearchSnapshot(JdbcTemplate jdbc,DataSource dataSource) {this.jdbc=jdbc;this.dataSource=dataSource;}
  public long rebuild(ProgramSearchGateway gateway,String index,String alias) {
    try(Connection snapshot=dataSource.getConnection()) {
      snapshot.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);snapshot.setAutoCommit(false);
      long start=watermark(snapshot);
      visit(snapshot,docs->gateway.bulk(index,docs,List.of()));
      snapshot.commit();
      var transaction=new TransactionTemplate(new DataSourceTransactionManager(dataSource));
      Long count=transaction.execute(status->{
        jdbc.queryForObject("SELECT generation FROM program_search_sync_state WHERE id=1 FOR UPDATE",Long.class);
        Long finalWatermark=jdbc.queryForObject("SELECT COALESCE(MAX(id),0) FROM program_search_outbox",Long.class);
        for(var event:jdbc.queryForList("SELECT id,program_id FROM program_search_outbox WHERE status IN ('PENDING','FAILED') AND id<=? ORDER BY id",finalWatermark)) {
          String id=event.get("program_id").toString();
          var doc=ProgramSearchSource.current(jdbc,id);
          gateway.bulk(index,doc==null?List.of():List.of(new ProgramSearchGateway.ProgramDocument(id,doc)),doc==null?List.of(id):List.of());
        }
        gateway.refresh(index);
        long expected;
        try {expected=visit(DataSourceUtils.getConnection(dataSource),docs->gateway.verifyDocuments(index,docs));}
        catch(SQLException error) {throw new IllegalStateException(error);}
        if(gateway.count(index)!=expected) throw new SearchUnavailableException("数据库和索引计数不一致");
        try {gateway.swapAlias(alias,index);}
        catch(RuntimeException uncertain) {if(!gateway.aliasPointsTo(alias,index)) throw uncertain;}
        jdbc.update("UPDATE program_search_outbox SET status='DONE',last_error=NULL WHERE status IN ('PENDING','FAILED') AND id<=?",finalWatermark);
        org.slf4j.LoggerFactory.getLogger(ProgramSearchSnapshot.class).info("院校索引快照及内容校验通过，起始水位={}，追平水位={}",start,finalWatermark);
        return expected;
      });
      return Objects.requireNonNull(count);
    } catch(SQLException error) {throw new IllegalStateException("读取院校搜索快照失败",error);}
  }
  private static long watermark(Connection connection) throws SQLException {
    try(var statement=connection.createStatement();var rows=statement.executeQuery("SELECT COALESCE(MAX(id),0) FROM program_search_outbox")) {rows.next();return rows.getLong(1);}
  }
  private static long visit(Connection connection,java.util.function.Consumer<List<ProgramSearchGateway.ProgramDocument>> consume) throws SQLException {
    var documents=new ArrayList<ProgramSearchGateway.ProgramDocument>();long count=0;
    try(var statement=connection.prepareStatement(ProgramSearchSource.SELECT+"WHERE p.owner_id='public' ORDER BY p.id")) {
      statement.setFetchSize(connection.getMetaData().getDatabaseProductName().equals("MySQL") ? Integer.MIN_VALUE : 500);
      try(var rows=statement.executeQuery()) {
        while(rows.next()) {
          var row=new HashMap<String,Object>();row.put("id",rows.getString("id"));row.put("payload",rows.getString("payload"));row.put("original",rows.getString("original"));
          documents.add(new ProgramSearchGateway.ProgramDocument(rows.getString("id"),ProgramSearchSource.document(row)));count++;
          if(documents.size()>=500) {consume.accept(List.copyOf(documents));documents.clear();}
        }
      }
    }
    if(!documents.isEmpty()) consume.accept(List.copyOf(documents));
    return count;
  }
}
