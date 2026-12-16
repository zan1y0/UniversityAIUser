package com.kaoyan.ai.architecture;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** 防止目录整理后重新引入跨层依赖或源码包与路径不一致。 */
class PackageArchitectureTest {
  private static final Path SOURCE = Path.of("src/main/java");

  @Test
  void sourcePathsMatchDeclaredPackagesAndControllersKeepDataAccessOut() throws Exception {
    try (var files = Files.walk(SOURCE)) {
      for (Path file : files.filter(p -> p.toString().endsWith(".java")).toList()) {
        String source = Files.readString(file);
        var declaration = Pattern.compile("(?m)^package ([\\w.]+);").matcher(source);
        assertTrue(declaration.find(), file.toString());
        assertEquals(SOURCE.resolve(declaration.group(1).replace('.', '/')).resolve(file.getFileName()),
            file, "包声明与文件路径不一致");
        if (declaration.group(1).startsWith("com.kaoyan.ai.controller.")) {
          assertFalse(Pattern.compile("(?m)^import com\\.kaoyan\\.ai\\.(mapper|repository)\\.")
              .matcher(source).find(), "Controller 不应直接访问数据层：" + file);
        }
        if (declaration.group(1).startsWith("com.kaoyan.ai.common.")) {
          assertFalse(Pattern.compile("(?m)^import com\\.kaoyan\\.ai\\.(service|controller|repository|mapper|model)\\.")
              .matcher(source).find(), "Common 不应依赖业务包：" + file);
        }
      }
    }
  }

  @Test
  void businessCallersDependOnServiceContractsAndOldLayoutsStayRetired() throws Exception {
    for (String retired : List.of("api", "persistence/entity", "persistence/mapper",
        "persistence/repository", "persistence/mybatis", "service/program")) {
      Path directory = SOURCE.resolve("com/kaoyan/ai").resolve(retired);
      if (Files.exists(directory)) {
        try (var files = Files.walk(directory)) {
          assertTrue(files.noneMatch(p -> p.toString().endsWith(".java")), "旧包仍有源码：" + retired);
        }
      }
    }
    try (var files = Files.walk(SOURCE)) {
      for (Path file : files.filter(p -> p.toString().endsWith(".java")).toList()) {
        String source = Files.readString(file);
        assertFalse(Pattern.compile("(?m)^import com\\.kaoyan\\.ai\\.service\\.[\\w.]+\\.impl\\.")
            .matcher(source).find(), "业务调用方应依赖服务接口：" + file);
      }
    }
  }
}
