package com.kaoyan.ai.infrastructure.search;

import static org.junit.jupiter.api.Assertions.*;
import com.kaoyan.ai.common.util.Jsons;
import com.kaoyan.ai.model.catalog.query.ProgramSearchQuery;
import com.kaoyan.ai.model.search.enums.SearchBizType;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** 实际 HTTP 网关的模拟协议测试；不冒充真实 ES 的分词/性能测试。 */
class SearchPaginationProtocolTests {
  @Test void bothSearchPathsTraverseMoreThanTenThousandWithPitAndSearchAfter() throws Exception {
    AtomicInteger searches=new AtomicInteger(),closed=new AtomicInteger();
    var mode=new java.util.concurrent.atomic.AtomicBoolean(false);
    var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
    server.createContext("/",exchange->{
      try {
        String path=exchange.getRequestURI().getPath();
        var request=exchange.getRequestBody().readAllBytes();
        com.fasterxml.jackson.databind.JsonNode output;
        if(path.endsWith("/_pit") && exchange.getRequestMethod().equals("POST")) output=Jsons.obj("id","pit");
        else if(path.equals("/_pit")) {closed.incrementAndGet();output=Jsons.obj("succeeded",true);}
        else {
          var body=Jsons.parse(new String(request,StandardCharsets.UTF_8));
          assertFalse(body.has("from"));assertTrue(body.has("pit"));searches.incrementAndGet();
          int start=body.has("search_after")?Integer.parseInt(body.path("search_after").get(1).asText())+1:0;
          int size=body.path("size").asInt();var hits=Jsons.arr();
          for(int n=start;n<Math.min(10050,start+size);n++) {
            String id=String.format("%05d",n);
            var source=mode.get()?Jsons.obj("programId",id,"program",Jsons.obj("id",id)):Jsons.obj("id",id,"bizType","ARTICLE");
            hits.add(Jsons.obj("_id",id,"_source",source,"sort",Jsons.arr().add(1).add(id).add(n)));
          }
          output=Jsons.obj("pit_id","pit","timed_out",false,"_shards",Jsons.obj("failed",0),"hits",Jsons.obj("total",Jsons.obj("value",10050,"relation","eq"),"hits",hits));
        }
        byte[] bytes=output.toString().getBytes(StandardCharsets.UTF_8);exchange.sendResponseHeaders(200,bytes.length);exchange.getResponseBody().write(bytes);
      } catch(Throwable error) {byte[] bytes=error.toString().getBytes(StandardCharsets.UTF_8);exchange.sendResponseHeaders(500,bytes.length);exchange.getResponseBody().write(bytes);}
      finally {exchange.close();}
    });
    server.start();
    try {
      var props=new ElasticsearchProperties();props.setUrl("http://127.0.0.1:"+server.getAddress().getPort());props.setUsername("");
      var client=new ElasticsearchHttpGateway(props);
      var globals=new GlobalSearchProperties();globals.setEnabled(true);
      var beans=new StaticListableBeanFactory(Map.of("client",client));
      var gateway=new GlobalSearchGateway(beans.getBeanProvider(ElasticsearchHttpGateway.class),globals);
      String pit=gateway.openPit();com.fasterxml.jackson.databind.JsonNode after=null;var found=new HashSet<String>();
      while(true) {
        var response=gateway.search("人工智能",List.of(SearchBizType.ARTICLE),100,pit,after);
        var hits=response.path("hits").path("hits");
        int count=Math.min(100,hits.size());for(int n=0;n<count;n++) assertTrue(found.add(hits.get(n).path("_id").asText()));
        if(hits.size()<=100) break;after=hits.get(99).path("sort");
      }
      gateway.closePit(pit);assertEquals(10050,found.size());
      mode.set(true);found.clear();String cursor=null;
      do {
        var page=client.search(new ProgramSearchQuery("计算机",2026,null,null,null,null,null,1,100,cursor));
        page.items().forEach(item->assertTrue(found.add(item.path("id").asText())));cursor=page.nextCursor();
      } while(cursor!=null);
      assertEquals(10050,found.size());assertEquals(2,closed.get());assertTrue(searches.get()>200);
    } finally {server.stop(0);}
  }
}
