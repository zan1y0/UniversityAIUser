package com.kaoyan.ai.service.news;

import com.fasterxml.jackson.databind.JsonNode;
import com.kaoyan.ai.repository.record.RecordRepository;
import java.util.HashSet;
import java.util.Set;

/** 政策列表和消息推送共用相同的院校、专业及地区匹配规则。 */
public record NewsAudience(Set<String> programIds, Set<String> regions, Set<String> schoolNames) {
  public static NewsAudience resolve(RecordRepository db, String user, int year,
      String programId, String region) {
    Set<String> programs = new HashSet<>();
    Set<String> regions = new HashSet<>();
    Set<String> schools = new HashSet<>();
    if (!programId.isBlank()) programs.add(programId);
    if (!region.isBlank()) regions.add(region);
    db.find("news_follows", user, user).filter(f -> f.path("year").asInt() == year)
        .ifPresent(f -> {
          f.path("programIds").forEach(p -> programs.add(p.asText()));
          if (!f.path("region").isNull()) regions.add(f.path("region").asText());
        });
    if (programId.isBlank()) db.find("profiles", user, user)
        .map(p -> p.path("targetProgramId").asText("")).filter(p -> !p.isBlank()).ifPresent(programs::add);
    for (String id : programs) db.find("programs", id, "public").ifPresent(p -> {
      String name = p.path("schoolName").asText("");
      if (!name.isBlank()) schools.add(name);
      String area = p.path("region").asText("");
      if (!area.isBlank()) regions.add(area);
    });
    return new NewsAudience(programs, regions, schools);
  }

  public boolean matches(JsonNode item) {
    if (!item.path("programId").isNull() && !programIds.contains(item.path("programId").asText())) return false;
    if (!item.path("region").isNull() && !regions.contains(item.path("region").asText())) return false;
    if ("schoolNotice".equals(item.path("category").asText()) && item.path("programId").isNull()
        && item.path("region").isNull()) {
      for (String school : schoolNames) {
        if (item.path("title").asText().contains(school)) return true;
        for (JsonNode source : item.path("sources")) {
          if (source.path("publisher").asText().contains(school)) return true;
        }
      }
      return false;
    }
    return true;
  }
}
