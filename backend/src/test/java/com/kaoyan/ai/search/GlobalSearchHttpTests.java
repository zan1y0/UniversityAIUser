package com.kaoyan.ai.search;

import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import com.kaoyan.ai.common.util.Jsons;
import com.kaoyan.ai.config.SecurityConfiguration;
import com.kaoyan.ai.controller.search.*;
import com.kaoyan.ai.model.search.dto.GlobalSearchPage;
import com.kaoyan.ai.service.search.*;
import com.kaoyan.ai.service.auth.*;
import com.kaoyan.ai.mapper.auth.IdentityMapper;
import com.kaoyan.ai.web.advice.ApiAdvice;
import com.kaoyan.ai.web.contract.ContractRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import java.util.*;

@WebMvcTest(properties="app.cors.allowed-origins=http://localhost")
@ContextConfiguration(classes={SecurityConfiguration.class,GlobalSearchController.class,SearchAdministrationController.class,ApiAdvice.class,ContractRegistry.class})
class GlobalSearchHttpTests {
  @Autowired MockMvc mvc;
  @MockBean GlobalSearchService search;
  @MockBean SearchIndexService indexes;
  @MockBean SessionService sessions;
  @MockBean JwtService jwt;
  @MockBean PermissionService permissions;
  @MockBean IdentityMapper identities;
  @BeforeEach void setup() {
    when(jwt.token(any())).thenReturn(Optional.empty());
    when(permissions.validate(anyString(),anyString(),any())).thenReturn(List.of("student:study:use"));
    when(sessions.user(any())).thenReturn("u");
    when(search.search(eq("u"),any())).thenReturn(new GlobalSearchPage(List.of(),0,false,null));
    when(search.detail(any(),anyString(),anyString(),any(),anyInt())).thenReturn(Jsons.obj("data",Jsons.obj("title","真实业务详情")));
    when(indexes.status()).thenReturn(Jsons.obj("events",List.of()));
  }
  private MockHttpSession session(String role) {
    var session=new MockHttpSession();session.setAttribute("userId","u");session.setAttribute("activeRole",role);session.setAttribute("authVersion",1);session.setAttribute("csrf","token");return session;
  }
  @Test void loginRolePermissionAndCsrfAreRequired() throws Exception {
    mvc.perform(post("/api/v1/global-search").contentType("application/json").content("{\"keyword\":\"人工智能\"}")).andExpect(status().isUnauthorized());
    mvc.perform(post("/api/v1/global-search").session(session("STUDENT")).contentType("application/json").content("{\"keyword\":\"人工智能\"}")).andExpect(status().isForbidden());
    for(String role:List.of("TEACHER","ADMIN"))
      mvc.perform(post("/api/v1/global-search").session(session(role)).header("X-CSRF-Token","token").contentType("application/json").content("{\"keyword\":\"人工智能\"}")).andExpect(status().isForbidden());
    when(permissions.validate(anyString(),eq("STUDENT"),any())).thenReturn(List.of());
    mvc.perform(post("/api/v1/global-search").session(session("STUDENT")).header("X-CSRF-Token","token").contentType("application/json").content("{\"keyword\":\"人工智能\"}")).andExpect(status().isForbidden());
  }
  @Test void validSearchIsEnvelopedAndUnknownRequestFieldsAreRejected() throws Exception {
    mvc.perform(post("/api/v1/global-search").session(session("STUDENT")).header("X-CSRF-Token","token").contentType("application/json").content("{\"keyword\":\"人工智能\",\"types\":[\"COURSE\"],\"pageSize\":20}")).andExpect(status().isOk()).andExpect(jsonPath("$.data.total").value(0));
    mvc.perform(post("/api/v1/global-search").session(session("STUDENT")).header("X-CSRF-Token","token").contentType("application/json").content("{\"keyword\":\"人工智能\",\"url\":\"https://example.test\"}")).andExpect(status().isBadRequest());
  }
  @Test void allFiveDetailRoutesRequireAuthentication() throws Exception {
    for(String url:List.of("/api/v1/practice/questions/q","/api/v1/catalog/courses/subjects/c","/api/v1/news/notices/a","/api/v1/schools/s","/api/v1/schools/programs/m?parentId=s")) {
      mvc.perform(get(url)).andExpect(status().isUnauthorized());
      mvc.perform(get(url).session(session("STUDENT"))).andExpect(status().isOk()).andExpect(jsonPath("$.data.data.title").value("真实业务详情"));
      mvc.perform(get(url).session(session("TEACHER"))).andExpect(status().isForbidden());
    }
  }
  @Test void indexAdministrationDoesNotAllowStudentsOrUnconfirmedRebuilds() throws Exception {
    mvc.perform(get("/api/v1/admin/search/status").session(session("STUDENT"))).andExpect(status().isForbidden());
    mvc.perform(get("/api/v1/admin/search/status").session(session("ADMIN"))).andExpect(status().isOk());
    mvc.perform(post("/api/v1/admin/search/rebuild").session(session("ADMIN")).header("X-CSRF-Token","token").contentType("application/json").content("{}")).andExpect(status().isBadRequest());
    verify(indexes,never()).rebuild();
  }
}
