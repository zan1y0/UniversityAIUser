/**
 * 文件说明：用真实 application.yml 验证 app.elasticsearch.sync.* 的嵌套配置能被 Spring Binder 正确绑定。
 */
package com.kaoyan.ai.infrastructure.search;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.bind.PropertySourcesPlaceholdersResolver;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;

class ElasticsearchPropertiesBindingTests {

  @Test
  void bindsNestedSyncSectionFromRealApplicationYaml() throws Exception { // 验证真实配置文件中的嵌套同步配置正确绑定。
    List<PropertySource<?>> yaml =
        new YamlPropertySourceLoader().load("application", new ClassPathResource("application.yml"));
    MutablePropertySources sources = new MutablePropertySources();
    sources.addFirst(
        new MapPropertySource(
            "test-overrides",
            Map.of(
                "app.elasticsearch.enabled", "true",
                "app.elasticsearch.sync.enabled", "true",
                "app.elasticsearch.sync.batch-size", "7",
                "app.elasticsearch.sync.interval-ms", "250")));
    yaml.forEach(sources::addLast);

    Binder binder =
        new Binder(
            ConfigurationPropertySources.from(sources),
            new PropertySourcesPlaceholdersResolver(sources));
    ElasticsearchProperties props =
        binder.bind("app.elasticsearch", Bindable.of(ElasticsearchProperties.class)).get();

    assertTrue(props.isEnabled());
    assertTrue(props.getSync().isEnabled());
    assertEquals(7, props.getSync().getBatchSize());
    assertEquals(250, props.getSync().getIntervalMs());
  }
}
