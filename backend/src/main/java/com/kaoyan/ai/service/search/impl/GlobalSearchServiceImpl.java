package com.kaoyan.ai.service.search.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.kaoyan.ai.common.exception.ApiException;
import com.kaoyan.ai.common.util.Jsons;
import com.kaoyan.ai.converter.search.GlobalSearchConverter;
import com.kaoyan.ai.infrastructure.search.*;
import com.kaoyan.ai.model.search.dto.*;
import com.kaoyan.ai.model.search.enums.SearchBizType;
import com.kaoyan.ai.model.search.query.GlobalSearchRequest;
import com.kaoyan.ai.repository.search.GlobalSearchSource;
import com.kaoyan.ai.service.search.GlobalSearchService;
import com.kaoyan.ai.service.catalog.CatalogService;
import java.util.*;
import org.springframework.stereotype.Service;
//处理用户搜索，返回搜索结果
@Service
public class GlobalSearchServiceImpl implements GlobalSearchService {
  private final GlobalSearchGateway gateway;
  private final SearchCursorCodec cursors;
  private final GlobalSearchSource source;
  private final CatalogService catalog;
  public GlobalSearchServiceImpl(GlobalSearchGateway gateway,SearchCursorCodec cursors,GlobalSearchSource source,CatalogService catalog) {
    this.gateway=gateway;this.cursors=cursors;this.source=source;this.catalog=catalog;
  }
  @Override public GlobalSearchPage search(String user,GlobalSearchRequest request) {
    String keyword=request.keyword()==null?"":request.keyword().strip();
    int size=request.pageSize()==null?20:request.pageSize();
    if(keyword.isBlank() || keyword.length()>100 || size<1 || size>100 || user==null || user.isBlank())
      throw new ApiException(400,"INVALID_REQUEST","请提供 1—100 字关键词，分页大小为 1—100");
    List<SearchBizType> types=request.types()==null?List.of():request.types().stream().distinct().sorted().toList();
    String scope=scope(user,keyword,types,size);
    String pit=null;boolean retain=false;
    try {
      JsonNode after=null;long seen=0;
      if(request.cursor()!=null && !request.cursor().isBlank()) {
        var cursor=cursors.decode(request.cursor(),scope);pit=cursor.path("pit").asText();after=cursor.path("sort");seen=cursor.path("seen").asLong();
      } else pit=gateway.openPit();
      JsonNode response=gateway.search(keyword,types,size,pit,after);
      pit=response.path("pit_id").asText(pit);
      var hits=response.path("hits").path("hits");
      var items=new ArrayList<SearchItemDTO>();
      for(int n=0;n<Math.min(size,hits.size());n++) {
        JsonNode hit=hits.get(n),stored=hit.path("_source");
        var type=SearchBizType.valueOf(stored.path("bizType").asText());
        String table=stored.path("sourceTable").asText(),id=stored.path("bizId").asText();
        /*ES 返回后，后端再核对数据库
        * - stored：ES 中的搜索文档。
  - current：重新查询数据库后生成的当前文档
        * */
        GlobalSearchDocument current=type==SearchBizType.SCHOOL?source.school(source.schoolName(id)):source.document(source.current(table,id));
        // 索引是最终一致投影，响应前再次以数据库校验公开状态与内容，不能泄露已撤回内容。
        if(current==null || !current.json().equals(stored)) throw new SearchUnavailableException("搜索索引正在同步，请稍后重试");
        Map<String,List<String>> highlights=new HashMap<>();
        for(String field:List.of("title","summary","content")) {
          JsonNode fragments=hit.path("highlight").path(field);
          if(!fragments.isMissingNode() && !fragments.isArray()) throw new SearchUnavailableException("高亮响应非法");
          var values=new ArrayList<String>();for(JsonNode fragment:fragments) {if(!fragment.isTextual()) throw new SearchUnavailableException("高亮内容非法");values.add(fragment.asText());}
          if(!values.isEmpty()) highlights.put(field,values);
        }

        //核对通过后，组装前端需要的字段
        items.add(new SearchItemDTO(current.id(),current.bizType(),id,current.parentId(),table,current.title(),current.summary(),current.tags(),highlights));
      }
      boolean more=hits.size()>size;
      String next=more?cursors.encode(pit,hits.get(size-1).path("sort"),scope,seen+items.size()):null;
      retain=more;
      //最终返回结果
      return new GlobalSearchPage(items,response.path("hits").path("total").path("value").asLong(),more,next);

    } catch(SearchUnavailableException error) {
      throw new ApiException(503,"DEPENDENCY_UNAVAILABLE",error.getMessage());
    } catch(IllegalArgumentException error) {
      throw new ApiException(503,"DEPENDENCY_UNAVAILABLE","搜索结果业务标识非法");
    } finally {
      if(pit!=null && !retain) try {gateway.closePit(pit);} catch(RuntimeException ignored) { /* PIT 仍会在 2 分钟后过期。 */ }
    }
  }
  @Override public void close(String user,String keyword,List<SearchBizType> types,int size,String cursor) {
    var value=cursors.decode(cursor,scope(user,keyword.strip(),types.stream().distinct().sorted().toList(),size));
    gateway.closePit(value.path("pit").asText());
  }
  private static String scope(String user,String keyword,List<SearchBizType> types,int size) {
    return SearchCursorCodec.scope("global\n"+user+"\n"+keyword+"\n"+types+"\n"+size);
  }
  @Override public ObjectNode detail(SearchBizType type,String id,String table,String parentId,int page) {
    ObjectNode data;
    String parent=null;
    switch(type) {
      case QUESTION -> {
        var stored=source.detail("questions",id);
        data=catalog.displayQuestion(stored);parent=data.path("subjectId").asText(null);
      }
      case COURSE -> {
        if(!Set.of("subjects","knowledge_trees").contains(table)) throw ApiException.missing();
        data=source.detail(table,id);
        if(table.equals("knowledge_trees")) data=catalog.publicTree(data);
        parent=data.path("subjectId").asText(data.path("programId").asText(null));
      }
      case ARTICLE -> {data=source.detail("notices",id);parent=data.path("programId").asText(null);}
      case SCHOOL -> {if(page<1 || page>10000) throw new ApiException(400,"INVALID_REQUEST","学校目录页码非法");data=source.schoolDetail(id,page);}
      case MAJOR -> {
        data=source.detail("programs",id);parent=GlobalSearchConverter.schoolId(data.path("schoolName").asText());
        if(parentId!=null && !parentId.equals(parent)) throw ApiException.missing();
      }
      default -> throw ApiException.missing();
    }
    return Jsons.obj("bizType",type,"bizId",id,"parentId",parent,"data",data);
  }
}
