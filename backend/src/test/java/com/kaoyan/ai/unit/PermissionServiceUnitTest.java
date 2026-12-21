/**
 * 文件说明：RBAC 身份校验的 Mockito 单元测试（JUnit 5 + Mockito）。
 * 外部依赖只有 MyBatis Mapper，全部打桩；被测类 PermissionService 用 @InjectMocks 真实构造。
 */
package com.kaoyan.ai.unit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;

import com.kaoyan.ai.common.exception.ApiException;
import com.kaoyan.ai.mapper.auth.IdentityMapper;
import com.kaoyan.ai.mapper.auth.RbacMapper;
import com.kaoyan.ai.model.auth.dto.projection.EmailAccount;
import com.kaoyan.ai.service.auth.impl.PermissionServiceImpl;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
@DisplayName("PermissionService 身份与角色校验（单元测试）")
class PermissionServiceUnitTest {

  @Mock RbacMapper mapper;
  @Mock IdentityMapper identities;
  @InjectMocks PermissionServiceImpl service;

  private static EmailAccount enabledAccount(long authVersion) {
    return new EmailAccount("u1", "u1@example.test", "测试用户", "hash", "ENABLED", Instant.now(),
        authVersion, 1L);
  }

  @Test
  @DisplayName("账号不存在时返回 401 UNAUTHENTICATED")
  void validate_unknownAccount_401() {
    given(identities.byId("u1")).willReturn(null);

    assertThatThrownBy(() -> service.validate("u1", "STUDENT", 1L))
        .isInstanceOf(ApiException.class)
        .satisfies(e -> {
          ApiException api = (ApiException) e;
          assertThat(api.status()).isEqualTo(401);
          assertThat(api.code()).isEqualTo("UNAUTHENTICATED");
        });
  }

  @Test
  @DisplayName("账号未启用（未验证邮箱）时返回 401")
  void validate_disabledAccount_401() {
    given(identities.byId("u1")).willReturn(
        new EmailAccount("u1", "u1@example.test", "测试用户", "hash", "PENDING", null, 1L, 1L));

    assertThatThrownBy(() -> service.validate("u1", "STUDENT", 1L))
        .isInstanceOf(ApiException.class)
        .hasMessageContaining("登录已失效");
  }

  @Test
  @DisplayName("认证版本不一致时返回 401，旧会话失效")
  void validate_staleAuthVersion_401() {
    given(identities.byId("u1")).willReturn(enabledAccount(3L));

    assertThatThrownBy(() -> service.validate("u1", "STUDENT", 2L))
        .isInstanceOf(ApiException.class)
        .hasMessageContaining("登录已失效");
  }

  @Test
  @DisplayName("请求的角色未授予时返回 403 ROLE_NOT_ASSIGNED")
  void validate_roleNotAssigned_403() {
    given(identities.byId("u1")).willReturn(enabledAccount(1L));
    given(mapper.roles("u1")).willReturn(List.of("STUDENT"));

    assertThatThrownBy(() -> service.validate("u1", "TEACHER", 1L))
        .isInstanceOf(ApiException.class)
        .satisfies(e -> {
          ApiException api = (ApiException) e;
          assertThat(api.status()).isEqualTo(403);
          assertThat(api.code()).isEqualTo("ROLE_NOT_ASSIGNED");
        });
  }

  @Test
  @DisplayName("身份与角色均通过时返回该角色的实时权限")
  void validate_ok_returnsPermissions() {
    given(identities.byId("u1")).willReturn(enabledAccount(1L));
    given(mapper.roles("u1")).willReturn(List.of("STUDENT"));
    given(mapper.permissions("STUDENT")).willReturn(List.of("practice:read", "plan:write"));

    assertThat(service.validate("u1", "STUDENT", 1L))
        .containsExactly("practice:read", "plan:write");
  }

  @Test
  @DisplayName("requireRole 传空角色时返回 403，不空指针")
  void requireRole_nullRole_403() {
    assertThatThrownBy(() -> service.requireRole("u1", null))
        .isInstanceOf(ApiException.class)
        .satisfies(e -> assertThat(((ApiException) e).status()).isEqualTo(403));
  }
}