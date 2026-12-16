/**
 * 文件说明：Spring Boot 后端启动入口，启用组件扫描与定时任务，装配接口、业务服务及基础设施。
 */
package com.kaoyan.ai;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Spring Boot 后端启动入口，启用组件扫描与定时任务，装配接口、业务服务及基础设施。
 */
@org.mybatis.spring.annotation.MapperScan(basePackages = "com.kaoyan.ai.mapper",
    annotationClass = org.apache.ibatis.annotations.Mapper.class)
@EnableScheduling
@SpringBootApplication
public class KaoyanAiApplication {
  /**
   * 启动当前程序入口并将命令行参数交给应用启动流程。
   *
   * @param args 程序启动参数
   */
  public static void main(String[] args) { // 启动当前程序入口并将命令行参数交给应用启动流程。
    SpringApplication.run(KaoyanAiApplication.class, args);
  }
}
