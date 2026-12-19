package com.kaoyan.ai.infrastructure.bootstrap;

import com.kaoyan.ai.infrastructure.search.GlobalSearchGateway;
import com.kaoyan.ai.infrastructure.search.ProgramSearchGateway;
import com.kaoyan.ai.service.catalog.ProgramSearchRebuildService;
import com.kaoyan.ai.service.search.SearchIndexService;
import jakarta.servlet.Filter;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "delivery.route")
class DeliveryBootstrap {
  @Bean
  Filter deliveryRouteHeader(@Value("${delivery.route}") String route) {
    return (request, response, chain) -> {
      ((HttpServletResponse) response).setHeader("X-Delivery-Route", route);
      chain.doFilter(request, response);
    };
  }

  @Bean
  @ConditionalOnProperty(name = "delivery.initialize-search", havingValue = "true")
  ApplicationListener<ApplicationReadyEvent> initializeDeliverySearch(
      ProgramSearchGateway programs, ProgramSearchRebuildService programIndex,
      GlobalSearchGateway global, SearchIndexService globalIndex) {
    return event -> {
      var log = System.getLogger(DeliveryBootstrap.class.getName());
      if (!programs.ready()) {
        log.log(System.Logger.Level.INFO, "Initializing delivery program search");
        log.log(System.Logger.Level.INFO, programIndex.rebuild().toString());
      }
      if (!global.aliasReady()) {
        log.log(System.Logger.Level.INFO, "Initializing delivery global search");
        log.log(System.Logger.Level.INFO, globalIndex.rebuild().toString());
      }
    };
  }
}
