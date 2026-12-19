package com.kaoyan.ai.controller.search;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.kaoyan.ai.common.util.Jsons;
import com.kaoyan.ai.model.search.enums.SearchBizType;
import com.kaoyan.ai.model.search.query.GlobalSearchRequest;
import com.kaoyan.ai.service.search.GlobalSearchService;
import com.kaoyan.ai.service.auth.SessionService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.*;
import org.springframework.security.access.prepost.PreAuthorize;

@RestController
@PreAuthorize("hasRole('STUDENT') and hasAuthority('student:study:use')")
public class GlobalSearchController {
  private final GlobalSearchService search;
  private final SessionService sessions;
  private final com.kaoyan.ai.web.contract.ContractRegistry contract;
  public GlobalSearchController(GlobalSearchService search,SessionService sessions,com.kaoyan.ai.web.contract.ContractRegistry contract) {this.search=search;this.sessions=sessions;this.contract=contract;}
/*这一层做三件事：
1. 检查请求格式。
2. 获取当前登录用户。
3. 把 JSON 转成 GlobalSearchRequest，交给业务 Service*/
  @PostMapping("/api/v1/global-search")
  public ObjectNode search(@RequestBody com.fasterxml.jackson.databind.JsonNode body,HttpServletRequest request) {
    contract.request("globalSearch",body,java.util.Map.of(),request);
    //拿到 Service 的结果，调用包装方法。search.search(...) 返回分页结果，作为 data 传给 envelope()
    return envelope(request,search.search(sessions.user(request),Jsons.MAPPER.convertValue(body,GlobalSearchRequest.class)));
  }
  @PostMapping("/api/v1/global-search/close")
  public ObjectNode close(@RequestBody GlobalSearchRequest body,HttpServletRequest request) {
    if(body.keyword()==null || body.cursor()==null) throw new com.kaoyan.ai.common.exception.ApiException(400,"INVALID_REQUEST","缺少游标上下文");
    search.close(sessions.user(request),body.keyword(),body.types()==null?java.util.List.of():body.types(),body.pageSize()==null?20:body.pageSize(),body.cursor());
    return envelope(request,Jsons.obj("closed",true));
  }
  @GetMapping("/api/v1/practice/questions/{id}")
  public ObjectNode question(@PathVariable String id,HttpServletRequest request) {return detail(request,SearchBizType.QUESTION,id,"questions",null,1);}
  @GetMapping("/api/v1/catalog/courses/{source}/{id}")
  public ObjectNode course(@PathVariable String source,@PathVariable String id,HttpServletRequest request) {return detail(request,SearchBizType.COURSE,id,source,null,1);}
  @GetMapping("/api/v1/news/notices/{id}")
  public ObjectNode article(@PathVariable String id,HttpServletRequest request) {return detail(request,SearchBizType.ARTICLE,id,"notices",null,1);}
  @GetMapping("/api/v1/schools/{id}")
  public ObjectNode school(@PathVariable String id,@RequestParam(defaultValue="1") int page,HttpServletRequest request) {return detail(request,SearchBizType.SCHOOL,id,"schools",null,page);}
  @GetMapping("/api/v1/schools/programs/{id}")
  public ObjectNode major(@PathVariable String id,@RequestParam(required=false) String parentId,HttpServletRequest request) {return detail(request,SearchBizType.MAJOR,id,"programs",parentId,1);}
  private ObjectNode detail(HttpServletRequest request,SearchBizType type,String id,String source,String parent,int page) {
    sessions.user(request);
    return envelope(request,search.detail(type,id,source,parent,page));
  }
  private static ObjectNode envelope(HttpServletRequest request,Object data) {return Jsons.obj("code","OK","message","ok","traceId",request.getAttribute("traceId"),"data",data);}
}
