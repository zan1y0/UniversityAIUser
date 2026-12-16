package com.kaoyan.ai.controller.search;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.kaoyan.ai.common.util.Jsons;
import com.kaoyan.ai.common.exception.ApiException;
import com.kaoyan.ai.service.search.SearchIndexService;
import com.kaoyan.ai.task.catalog.ProgramSearchOutboxWorker;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.*;
import org.springframework.security.access.prepost.PreAuthorize;

@RestController
@PreAuthorize("hasRole('ADMIN')")
public class SearchAdministrationController {
  private final SearchIndexService indexes;
  private final ObjectProvider<ProgramSearchOutboxWorker> programs;
  public SearchAdministrationController(SearchIndexService indexes,ObjectProvider<ProgramSearchOutboxWorker> programs) {this.indexes=indexes;this.programs=programs;}
  @GetMapping("/api/v1/admin/search/status")
  public ObjectNode status(HttpServletRequest request) {return envelope(request,indexes.status());}
  @PostMapping("/api/v1/admin/search/replay/{pipeline}/{id}")
  public ObjectNode replay(@PathVariable String pipeline,@PathVariable long id,HttpServletRequest request) {
    if(id<1) throw new ApiException(400,"INVALID_REQUEST","事件 ID 非法");
    int updated;
    if(pipeline.equals("global")) updated=indexes.replay(id);
    else if(pipeline.equals("program") && programs.getIfAvailable()!=null) updated=programs.getObject().replay(id);
    else throw ApiException.missing();
    return envelope(request,Jsons.obj("replayed",updated));
  }
  @PostMapping("/api/v1/admin/search/reconcile")
  public ObjectNode reconcile(HttpServletRequest request) {return envelope(request,Jsons.obj("enqueued",indexes.reconcile()));}
  @PostMapping("/api/v1/admin/search/rebuild")
  public ObjectNode rebuild(@RequestBody JsonNode body,HttpServletRequest request) {
    if(!"CREATE_NEW_GLOBAL_INDEX_AND_SWITCH".equals(body.path("confirmation").asText()) || body.path("backupReference").asText().isBlank())
      throw new ApiException(400,"INVALID_REQUEST","重建前须完成备份与迁移验证，并提供确认及备份记录");
    return envelope(request,indexes.rebuild());
  }
  private static ObjectNode envelope(HttpServletRequest request,Object data) {return Jsons.obj("code","OK","message","ok","traceId",request.getAttribute("traceId"),"data",data);}
}
