package com.kaoyan.ai.infrastructure.search;

import java.sql.*;
import java.util.*;
import org.h2.api.Trigger;
import com.kaoyan.ai.common.util.Jsons;

/** H2 与 MySQL 采用相同的事务写入屏障/事件语义，测试不再手工伪造事件替代触发器。 */
public class SearchOutboxTrigger implements Trigger {
  private String table;
  private final Map<String,Integer> columns=new HashMap<>();
  @Override public void init(Connection connection,String schema,String trigger,String tableName,boolean before,int type) throws SQLException {
    table=tableName.toLowerCase(Locale.ROOT);
    try(var statement=connection.prepareStatement("SELECT * FROM "+table+" WHERE 1=0")) {
      var metadata=statement.getMetaData();
      for(int n=1;n<=metadata.getColumnCount();n++) columns.put(metadata.getColumnName(n).toLowerCase(Locale.ROOT),n-1);
    }
  }
  @Override public void fire(Connection connection,Object[] oldRow,Object[] newRow) throws SQLException {
    Object[] row=newRow==null?oldRow:newRow;
    String source=table.equals("program_catalog_archive")?"programs":table;
    String id=row[columns.get(table.equals("program_catalog_archive")?"program_id":"id")].toString();
    try(var statement=connection.createStatement()) {
      if(source.equals("programs")) {
        statement.executeUpdate("UPDATE program_search_sync_state SET generation=generation+1 WHERE id=1");
        try(var insert=connection.prepareStatement("INSERT INTO program_search_outbox(program_id) VALUES (?)")) {insert.setString(1,id);insert.executeUpdate();}
      }
      statement.executeUpdate("UPDATE global_search_state SET generation=generation+1 WHERE id=1");
    }
    String oldSchool=null;
    if(table.equals("programs") && oldRow!=null) oldSchool=Jsons.parse(oldRow[columns.get("payload")].toString()).path("schoolName").asText(null);
    try(var insert=connection.prepareStatement("INSERT INTO global_search_outbox(source_table,biz_id,old_school) VALUES (?,?,?)")) {
      insert.setString(1,source);insert.setString(2,id);insert.setString(3,oldSchool);insert.executeUpdate();
    }
  }
}
