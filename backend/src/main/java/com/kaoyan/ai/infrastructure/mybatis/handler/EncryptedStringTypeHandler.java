/**
 * 文件说明：MyBatis 加密字符串类型处理器，把敏感列写入时加密、读取时解密，供 SQL 映射按列指定。
 */
package com.kaoyan.ai.infrastructure.mybatis.handler;

import com.kaoyan.ai.security.crypto.FieldCipher;
import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import org.apache.ibatis.type.BaseTypeHandler;
import org.apache.ibatis.type.JdbcType;

/**
 * 加密字符串处理器：默认构造满足 MyBatis 反射实例化要求，密钥由 {@link FieldCipher} 在启动时静态注入。
 * <p>在注解 SQL 中通过 {@code #{content,typeHandler=...}} 指定；读取结果映射同样可以按列指定。</p>
 */
public class EncryptedStringTypeHandler extends BaseTypeHandler<String> {
  private static volatile FieldCipher cipher;

  /**
   * 安装字段加密组件，由 {@link FieldCipher} 初始化时调用。
   *
   * @param fieldCipher 字段加密组件
   */
  public static void install(FieldCipher fieldCipher) {
    cipher = fieldCipher;
  }

  /**
   * 读取已安装的字段加密组件。
   *
   * @return 字段加密组件
   */
  static FieldCipher cipher() {
    FieldCipher current = cipher;
    if (current == null) throw new IllegalStateException("字段加密组件尚未初始化，无法读写加密列");
    return current;
  }

  @Override
  public void setNonNullParameter(PreparedStatement ps, int i, String parameter, JdbcType jdbcType)
      throws SQLException {
    ps.setString(i, cipher().encrypt(parameter));
  }

  @Override
  public String getNullableResult(ResultSet rs, String columnName) throws SQLException {
    return cipher().decrypt(rs.getString(columnName));
  }

  @Override
  public String getNullableResult(ResultSet rs, int columnIndex) throws SQLException {
    return cipher().decrypt(rs.getString(columnIndex));
  }

  @Override
  public String getNullableResult(CallableStatement cs, int columnIndex) throws SQLException {
    return cipher().decrypt(cs.getString(columnIndex));
  }
}