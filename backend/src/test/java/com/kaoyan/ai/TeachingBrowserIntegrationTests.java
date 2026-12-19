package com.kaoyan.ai;

import com.kaoyan.ai.model.auth.data.UserAccount;
import com.kaoyan.ai.repository.auth.UserAccountRepository;
import com.kaoyan.ai.mapper.auth.IdentityMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import static org.junit.jupiter.api.Assertions.*;

// 启动 15174 端口的 Vite preview，代理至 18090；设置 RUN_TEACHING_BROWSER_E2E=1 后单独运行本测试。
@EnabledIfEnvironmentVariable(named="RUN_TEACHING_BROWSER_E2E", matches="1")
@SpringBootTest(classes=KaoyanAiApplication.class, webEnvironment=SpringBootTest.WebEnvironment.DEFINED_PORT, properties={
 "server.port=18090","app.cors.allowed-origins=http://127.0.0.1:15174",
 "spring.datasource.url=jdbc:h2:mem:teachingbrowser;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
 "app.seed-local=false","app.mq.enabled=false","app.learning.kafka.enabled=false",
 "app.cache.redis-enabled=false","app.global-search.enabled=false","app.global-search.sync-enabled=false","app.elasticsearch.enabled=false",
 "app.files-directory=./.tmp/teaching-browser-files"
})
@ActiveProfiles("local")
class TeachingBrowserIntegrationTests {
 @Autowired UserAccountRepository users;
 @Autowired IdentityMapper identities;
 @Test void browserRoundTrip() throws Exception {
   account("10000000-0000-4000-8000-000000000001","student",false);
   account("10000000-0000-4000-8000-000000000002","teacher",true);
   account("10000000-0000-4000-8000-000000000003","other",false);
   var process = new ProcessBuilder("node", "tests/e2e/teaching-real-check.mjs")
       .directory(Path.of("../frontend").toFile()).redirectErrorStream(true).start();
   String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
   System.out.println(output);
   assertEquals(0, process.waitFor(), output);
 }
 private void account(String id,String name,boolean teacher) {
   var account=new UserAccount(id,name,name,new BCryptPasswordEncoder(4).encode("Local-Teaching-123456"));
   if (teacher) users.createTeacher(account); else users.create(account);
   identities.markDevelopmentAccount(id,name+"@example.test");
   if (teacher) identities.changePassword(id,account.passwordHash());
 }
}
