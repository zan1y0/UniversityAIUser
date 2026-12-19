/**
 * 文件说明：数据库敏感字段加解密组件的单元测试，覆盖版本前缀、明文兼容与篡改拒绝。
 */
package com.kaoyan.ai.security.crypto;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

/** 验证字段加密只影响密文格式与读写边界，不改变业务明文语义。 */
class FieldCipherTests {

  private FieldCipher cipher(boolean strict) { // 构造使用固定测试材料与严格模式的字段加密组件。
    var properties = new CryptoProperties();
    properties.getDatabase().setKey("unit-test-field-material");
    properties.getDatabase().setStrict(strict);
    var cipher = new FieldCipher(properties, new MockEnvironment());
    cipher.init();
    return cipher;
  }

  @Test void encryptsWithVersionPrefixAndRoundTrips() { // 密文带版本前缀且可还原为原文。
    var cipher = cipher(true);
    String plaintext = "你好，落库加密 😊\n第二行";
    String stored = cipher.encrypt(plaintext);
    assertTrue(stored.startsWith(FieldCipher.PREFIX));
    assertNotEquals(plaintext, stored);
    assertEquals(plaintext, cipher.decrypt(stored));
  }

  @Test void blankKeyAndNullTextStayTolerable() { // 空串可往返，null 原样返回，避免可选留言导致空指针。
    var cipher = cipher(true);
    assertEquals("", cipher.decrypt(cipher.encrypt("")));
    assertNull(cipher.encrypt(null));
    assertNull(cipher.decrypt(null));
  }

  @Test void legacyPlaintextRowsAreReturnedAsIs() { // 历史明文行没有前缀，读取时按原值返回，不需要数据迁移。
    var cipher = cipher(true);
    assertEquals("历史明文", cipher.decrypt("历史明文"));
    assertFalse(FieldCipher.isEncrypted("历史明文"));
    assertTrue(FieldCipher.isEncrypted(cipher.encrypt("新数据")));
  }

  @Test void tamperedCiphertextIsRejectedInStrictMode() { // 篡改密文在严格模式下抛错，而不是返回错误明文。
    var cipher = cipher(true);
    String stored = cipher.encrypt("不可篡改");
    String tampered = stored.substring(0, stored.length() - 2)
        + (stored.endsWith("A") ? "BB" : "AA");
    assertThrows(AesGcm.CipherFailureException.class, () -> cipher.decrypt(tampered));
  }

  @Test void differentKeyMaterialCannotDecrypt() { // 不同密钥材料无法解开对方密文，证明密钥确实参与认证。
    var first = cipher(true);
    var properties = new CryptoProperties();
    properties.getDatabase().setKey("another-unit-test-material");
    properties.getDatabase().setStrict(true);
    var second = new FieldCipher(properties, new MockEnvironment());
    second.init();
    assertThrows(AesGcm.CipherFailureException.class,
        () -> second.decrypt(first.encrypt("跨密钥不可读")));
  }
}