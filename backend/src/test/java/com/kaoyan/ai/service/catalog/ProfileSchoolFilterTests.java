package com.kaoyan.ai.service.catalog;

import static com.kaoyan.ai.common.util.Jsons.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.kaoyan.ai.repository.catalog.ProgramQueryRepository;
import com.kaoyan.ai.repository.record.RecordRepository;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;

class ProfileSchoolFilterTests {
  @Test void exactSelectionExcludesSimilarSchoolNamesWithoutChangingFuzzySearch() throws Exception {
    var source = mock(DataSource.class);
    var connection = mock(Connection.class);
    var metadata = mock(DatabaseMetaData.class);
    when(source.getConnection()).thenReturn(connection);
    when(connection.getMetaData()).thenReturn(metadata);
    when(metadata.getDatabaseProductName()).thenReturn("H2");
    var records = mock(RecordRepository.class);
    when(records.list("programs", "public")).thenReturn(List.of(
        obj("id", "a", "schoolName", "测试大学", "year", 2026),
        obj("id", "b", "schoolName", "测试大学医学院", "year", 2026),
        obj("id", "old", "schoolName", "测试大学", "year", 2025)));
    var repository = new ProgramQueryRepository(null, records, source);
    var exact = repository.search(obj("year", 2026, "school", "测试大学", "schoolExact", true));
    assertEquals(1, exact.path("total").asInt());
    assertEquals("a", exact.path("items").get(0).path("id").asText());
    assertEquals(2, repository.search(obj("year", 2026, "school", "测试大学")).path("total").asInt());
  }
}
