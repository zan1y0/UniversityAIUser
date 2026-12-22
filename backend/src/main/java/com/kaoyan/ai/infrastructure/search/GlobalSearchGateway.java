package com.kaoyan.ai.infrastructure.search;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.kaoyan.ai.common.util.Jsons;
import com.kaoyan.ai.model.search.enums.SearchBizType;
import java.util.*;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.beans.factory.annotation.Autowired;

/** 独立别名、共享 TLS/认证 REST 传输；查询始终加服务端权限和发布状态过滤。 */

//负责组装全文搜索请求：
// 指定搜索字段、匹配权重、公开状态过滤、排序、高亮和分页，再交给上面的 HTTP 网关执行
@Component
public class GlobalSearchGateway {
  private final ObjectProvider<ElasticsearchHttpGateway> clients;
  private final GlobalSearchProperties props;
  private final GlobalSearchQueryPlanner planner;
  public GlobalSearchGateway(ObjectProvider<ElasticsearchHttpGateway> clients, GlobalSearchProperties props) {
    this(clients,props,null);
  }
  @Autowired
  public GlobalSearchGateway(ObjectProvider<ElasticsearchHttpGateway> clients, GlobalSearchProperties props,GlobalSearchQueryPlanner planner) {
    this.clients=clients; this.props=props;this.planner=planner;
  }
  public ElasticsearchHttpGateway client() {
    var client=clients.getIfAvailable();
    if (!props.isEnabled() || client==null) throw new SearchUnavailableException("全局搜索未启用");
    client.protectAlias(props.getIndexAlias());
    return client;
  }
  public String openPit() {
    JsonNode result=client().request("POST", "/"+props.getIndexAlias()+"/_pit?keep_alive=2m", null, 5000, false);
    if (result==null || result.path("id").asText().isBlank()) throw new SearchUnavailableException("无法创建搜索快照");
    return result.path("id").asText();
  }
  public boolean aliasReady() {
    JsonNode aliases=client().request("GET","/_alias/"+props.getIndexAlias(),null,5000,true);
    if(aliases==null || !aliases.isObject()) return false;
    for(JsonNode index:aliases) if(index.path("aliases").has(props.getIndexAlias())) return true;
    return false;
  }
  public void closePit(String pit) {
    client().request("DELETE", "/_pit", Jsons.obj("id", pit), 5000, false);
  }
  public JsonNode search(String keyword, List<SearchBizType> types, int size, String pit, JsonNode after) {
    var plan=planner==null?GlobalSearchQueryPlanner.plan(keyword,List.of()):planner.plan(keyword);
    //planner.plan() 会将把输入的词拆开
    var body=body(keyword, types, size, pit, after,plan);
    JsonNode response;
    //发送到 ES 执行分词和检索
    try {response=client().request("POST", "/_search", body, 5000, false);}
    catch(SearchUnavailableException error) {
      if(error.getMessage().contains("search_context_missing_exception") || error.getMessage().contains("resource_not_found_exception"))
        throw new com.kaoyan.ai.common.exception.ApiException(400,"INVALID_CURSOR","搜索快照已过期，请重新搜索");
      throw error;
    }
    SearchResponseValidator.hits(response);
    for (JsonNode hit:response.path("hits").path("hits")) {
      if (!hit.path("sort").isArray() || hit.path("sort").isEmpty()) throw new SearchUnavailableException("搜索响应缺少游标排序值");
      if (!hit.path("_id").asText().equals(hit.path("_source").path("id").asText())) throw new SearchUnavailableException("搜索命中标识不一致");
    }
    return response;
  }
  public static ObjectNode body(String keyword, List<SearchBizType> types, int size, String pit, JsonNode after) {
    return body(keyword,types,size,pit,after,GlobalSearchQueryPlanner.plan(keyword,List.of()));
  }
  public static ObjectNode body(String keyword, List<SearchBizType> types, int size, String pit, JsonNode after,GlobalSearchQueryPlanner.Plan plan) {
    var body=Jsons.obj("size",size+1,"track_total_hits",true,"pit",Jsons.obj("id",pit,"keep_alive","2m"));
    if (after!=null) body.set("search_after",after);
    var bool=body.putObject("query").putObject("bool");
    var filter=bool.putArray("filter");
    filter.add(Jsons.obj("term",Jsons.obj("status","PUBLISHED")));
    filter.add(Jsons.obj("term",Jsons.obj("visibility","PUBLIC")));
    filter.add(Jsons.obj("term",Jsons.obj("ownerId","public")));
    if (!types.isEmpty()) filter.add(Jsons.obj("terms",Jsons.obj("bizType",types)));
    if(!plan.schoolIds().isEmpty()) {
      // 专业必须属于该学校；文章/题目/课程仍可按正文提到的学校检索。
      filter.add(Jsons.obj("bool",Jsons.obj("minimum_should_match",1,"should",List.of(
          Jsons.obj("bool",Jsons.obj("must_not",Jsons.obj("terms",Jsons.obj("bizType",List.of("MAJOR","SCHOOL"))))),
          Jsons.obj("bool",Jsons.obj("filter",List.of(Jsons.obj("term",Jsons.obj("bizType","MAJOR")),Jsons.obj("terms",Jsons.obj("parentId",plan.schoolIds()))))),
          Jsons.obj("bool",Jsons.obj("filter",List.of(Jsons.obj("term",Jsons.obj("bizType","SCHOOL")),Jsons.obj("terms",Jsons.obj("bizId",plan.schoolIds())))))))));
    }

    var matching=bool.putArray("must").addObject().putObject("bool");
    matching.put("minimum_should_match",1);
    var should=matching.putArray("should");
    should.add(Jsons.obj("term",Jsons.obj("programCode",Jsons.obj("value",keyword,"boost",30))));
    should.add(Jsons.obj("term",Jsons.obj("title.keyword",Jsons.obj("value",keyword,"boost",20))));
    should.add(Jsons.obj("match_phrase",Jsons.obj("title",Jsons.obj("query",keyword,"boost",8))));
    //构造 ES 搜索语句
    should.add(Jsons.obj("multi_match",Jsons.obj("query",keyword,"fields",List.of("title^4","summary^2","content","keywords^3"),"type","cross_fields","operator","and")));
    //全文匹配的核心代码：
    if(!plan.text().equals(keyword)) {
      should.add(Jsons.obj("multi_match",Jsons.obj("query",plan.text(),"fields",List.of("title^4","summary^2","content","keywords^3"),"type","cross_fields","operator","and")));
    }
    body.set("sort",Jsons.MAPPER.valueToTree(List.of(Jsons.obj("_score","desc"),Jsons.obj("id","asc"))));
    var highlight=body.putObject("highlight");
    // 高亮使用同一业务分词边界；仅在展示阶段标出各命中词，不改变检索的 AND 约束。
    highlight.set("highlight_query",Jsons.obj("multi_match",Jsons.obj("query",plan.text(),"fields",List.of("title","summary","content","keywords"),"operator","or")));
    highlight.set("pre_tags",Jsons.arr().add("<mark>")); highlight.set("post_tags",Jsons.arr().add("</mark>"));
    highlight.put("require_field_match",false);
    var fields=highlight.putObject("fields");
    fields.putObject("title").put("number_of_fragments",0);
    fields.putObject("summary").put("fragment_size",180).put("number_of_fragments",1);
    fields.putObject("content").put("fragment_size",180).put("number_of_fragments",1);
    return body;
  }
  public void createIndex(String name) { client().request("PUT","/"+name,GlobalSearchMapping.build(),5000,false); }
  public JsonNode scan(ObjectNode body) {
    var response=client().request("POST","/_search",body,10000,false);
    SearchResponseValidator.hits(response);
    return response;
  }
  public void verify(String index, List<ProgramSearchGateway.ProgramDocument> docs) {
    if (!differences(index,docs).isEmpty()) throw new SearchUnavailableException("索引内容与数据库不一致");
  }
  /** 分批比对当前内容，仅返回真正缺失或变化的文档；传输/协议错误不能当作差异吞掉。 */
  public List<ProgramSearchGateway.ProgramDocument> differences(String index, List<ProgramSearchGateway.ProgramDocument> docs) {
    if (docs.isEmpty()) return List.of();
    JsonNode response=client().request("POST","/"+index+"/_mget",Jsons.obj("ids",docs.stream().map(ProgramSearchGateway.ProgramDocument::id).toList()),10000,false);
    if (response==null || !response.path("docs").isArray() || response.path("docs").size()!=docs.size()) throw new SearchUnavailableException("索引内容校验响应非法");
    var changed=new ArrayList<ProgramSearchGateway.ProgramDocument>();
    for (int n=0;n<docs.size();n++) {
      var hit=response.path("docs").get(n);
      if (hit.hasNonNull("error") || !hit.path("found").isBoolean() || !docs.get(n).id().equals(hit.path("_id").asText())
          || (hit.path("found").asBoolean() && !hit.path("_source").isObject())) throw new SearchUnavailableException("索引内容校验响应非法");
      if (!hit.path("found").asBoolean() || !docs.get(n).document().equals(hit.path("_source"))) changed.add(docs.get(n));
    }
    return List.copyOf(changed);
  }
}
