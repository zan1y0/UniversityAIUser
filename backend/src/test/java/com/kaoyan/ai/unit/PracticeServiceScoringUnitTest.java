/**
 * 文件说明：练习判分与作答校验的纯单元测试（JUnit 5），直接构造 PracticeService，不启动 Spring 容器。
 * 只验证 validateAnswer / correct 两个纯逻辑方法：题型匹配、选项归属、空作答、数值精度、多选无序。
 */
package com.kaoyan.ai.unit;

import static com.kaoyan.ai.common.util.Jsons.parse;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.kaoyan.ai.common.exception.ApiException;
import com.kaoyan.ai.service.practice.PracticeService;
import com.kaoyan.ai.service.practice.impl.PracticeServiceImpl;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

@DisplayName("PracticeService 判分与作答校验（单元测试）")
class PracticeServiceScoringUnitTest {

  /** 判分方法不依赖任何协作对象，直接传 null 构造即可证明其无外部依赖。 */
  private final PracticeService service = new PracticeServiceImpl(null, null, null, null, null, null);

  private static JsonNode json(String text) {
    return parse(text);
  }

  @Nested
  @DisplayName("correct 判定")
  class Correct {

    @Test
    @DisplayName("数值题忽略小数位差异，3.50 与 3.5 判定正确")
    void numeric_ignoresScale() {
      assertThat(service.correct(json("{\"kind\":\"numeric\",\"value\":\"3.50\"}"),
          json("{\"kind\":\"numeric\",\"value\":\"3.5\"}"))).isTrue();
    }

    @Test
    @DisplayName("数值题不同值判定错误")
    void numeric_differentValue() {
      assertThat(service.correct(json("{\"kind\":\"numeric\",\"value\":\"3.5\"}"),
          json("{\"kind\":\"numeric\",\"value\":\"3.6\"}"))).isFalse();
    }

    @Test
    @DisplayName("多选题选项顺序与重复不影响判定")
    void multipleChoice_orderInsensitive() {
      assertThat(service.correct(json("{\"kind\":\"multipleChoice\",\"optionIds\":[\"A\",\"B\"]}"),
          json("{\"kind\":\"multipleChoice\",\"optionIds\":[\"B\",\"A\",\"A\"]}"))).isTrue();
    }

    @Test
    @DisplayName("多选题漏选判定错误")
    void multipleChoice_missingOption() {
      assertThat(service.correct(json("{\"kind\":\"multipleChoice\",\"optionIds\":[\"A\",\"B\"]}"),
          json("{\"kind\":\"multipleChoice\",\"optionIds\":[\"A\"]}"))).isFalse();
    }

    @Test
    @DisplayName("文本题忽略首尾空白")
    void text_trimsWhitespace() {
      assertThat(service.correct(json("{\"kind\":\"text\",\"content\":\"光合作用\"}"),
          json("{\"kind\":\"text\",\"content\":\"  光合作用  \"}"))).isTrue();
    }

    @Test
    @DisplayName("文本题内容不同判定错误")
    void text_differentContent() {
      assertThat(service.correct(json("{\"kind\":\"text\",\"content\":\"光合作用\"}"),
          json("{\"kind\":\"text\",\"content\":\"呼吸作用\"}"))).isFalse();
    }

    @Test
    @DisplayName("单选题按对象结构比较，选项不同判定错误")
    void singleChoice_differentOption() {
      assertThat(service.correct(json("{\"kind\":\"singleChoice\",\"optionId\":\"A\"}"),
          json("{\"kind\":\"singleChoice\",\"optionId\":\"B\"}"))).isFalse();
    }
  }

  @Nested
  @DisplayName("validateAnswer 校验")
  class ValidateAnswer {

    private static final String QUESTION =
        "{\"kind\":\"singleChoice\",\"options\":[{\"id\":\"A\"},{\"id\":\"B\"}]}";

    @Test
    @DisplayName("合法作答通过校验")
    void valid_singleChoice() {
      assertThatCode(() -> service.validateAnswer(json(QUESTION),
          json("{\"kind\":\"singleChoice\",\"optionId\":\"A\"}"))).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("作答类型与题目不匹配时拒绝，错误码 VALIDATION_FAILED")
    void rejects_kindMismatch() {
      assertThatThrownBy(() -> service.validateAnswer(json(QUESTION),
          json("{\"kind\":\"numeric\",\"value\":\"1\"}")))
          .isInstanceOf(ApiException.class)
          .satisfies(e -> {
            ApiException api = (ApiException) e;
            assertThat(api.status()).isEqualTo(422);
            assertThat(api.code()).isEqualTo("VALIDATION_FAILED");
          });
    }

    @Test
    @DisplayName("选项不属于该题时拒绝")
    void rejects_optionNotInQuestion() {
      assertThatThrownBy(() -> service.validateAnswer(json(QUESTION),
          json("{\"kind\":\"singleChoice\",\"optionId\":\"C\"}")))
          .isInstanceOf(ApiException.class)
          .hasMessageContaining("选项不属于该题");
    }

    @Test
    @DisplayName("多选里任一选项不属于该题时拒绝")
    void rejects_multipleChoiceWithUnknownOption() {
      String question =
          "{\"kind\":\"multipleChoice\",\"options\":[{\"id\":\"A\"},{\"id\":\"B\"}]}";
      assertThatThrownBy(() -> service.validateAnswer(json(question),
          json("{\"kind\":\"multipleChoice\",\"optionIds\":[\"A\",\"Z\"]}")))
          .isInstanceOf(ApiException.class)
          .hasMessageContaining("选项不属于该题");
    }

    @Test
    @DisplayName("空作答（空白文本）时拒绝")
    void rejects_blankAnswer() {
      assertThatThrownBy(() -> service.validateAnswer(json("{\"kind\":\"text\"}"),
          json("{\"kind\":\"text\",\"content\":\"   \"}")))
          .isInstanceOf(ApiException.class)
          .hasMessageContaining("答案不能为空");
    }

    @Test
    @DisplayName("单选题缺少 optionId 时按空作答拒绝")
    void rejects_singleChoiceWithoutOption() {
      assertThatThrownBy(() -> service.validateAnswer(json(QUESTION),
          json("{\"kind\":\"singleChoice\"}")))
          .isInstanceOf(ApiException.class)
          .hasMessageContaining("答案不能为空");
    }
  }
}