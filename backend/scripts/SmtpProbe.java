/**
 * 文件说明：SMTP 调试入口，通过指定服务器配置验证邮件连接及发送，供本地邮件接入排查使用。
 */
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import java.io.*;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

/**
 * SMTP 发信自检（不经过 Spring / 不依赖任何第三方库）。
 *
 * 为什么不用 PowerShell：本机 Windows PowerShell 5.1 的 SslStream 走 Schannel，
 * 在这台机器上握手报 “No credentials are available in the security package”，
 * 而 Java 后端用的 JSSE 不受影响；用 Java 测才能复现后端真实行为。
 *
 * 用法（JDK 17 单文件直接运行，JDK 11+ 支持）：
 * cd D:\STUDY\UniversityAIUser
 * & "C:\Program Files\Java\jdk-17\bin\java.exe" scripts\SmtpProbe.java `
 * -host smtp.qq.com -port 587 -user 1069168265@qq.com -to 1069168265@qq.com
 * 密码不写在命令行：省略 -pass 时会从控制台读取（不回显），避免进 PowerShell 历史记录。
 *
 * 参数：
 * -host  SMTP 服务器           默认 smtp.qq.com
 * -port  587(STARTTLS) / 465(隐式TLS)
 * -user  登录账号（完整邮箱）   必填
 * -pass  授权码/应用专用密码    省略则交互输入
 * -from  发件人                 默认等于 -user（多数服务商要求两者一致）
 * -to    收件人                 默认等于 -user
 *
 * SMTP 调试入口，通过指定服务器配置验证邮件连接及发送，供本地邮件接入排查使用。
 */
public class SmtpProbe {
  private static BufferedReader in;
  private static OutputStream out;

  /**
   * 启动当前程序入口并将命令行参数交给应用启动流程。
   *
   * @param args 程序启动参数
   * @throws Exception 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  public static void main(String[] args) throws Exception { // 读取 SMTP 参数，建立加密连接并认证，发送自检邮件。
    String host = "smtp.qq.com", user = null, pass = null, from = null, to = null;
    int port = 587;
    for (int i = 0; i < args.length - 1; i++) {
      String v = args[i + 1];
      switch (args[i]) {
        case "-host" -> host = v;
        case "-port" -> port = Integer.parseInt(v);
        case "-user" -> user = v;
        case "-pass" -> pass = v;
        case "-from" -> from = v;
        case "-to" -> to = v;
        default -> { }
      }
    }
    if (user == null) usage("缺少 -user");
    if (to == null) to = user;
    if (from == null) from = user;
    if (pass == null) {
      Console c = System.console();
      if (c == null) usage("没有可交互的控制台，请用 -pass 传入授权码");
      pass = new String(c.readPassword("请输入 %s 的 SMTP 授权码：", user));
    }
    boolean implicitTls = port == 465;

    System.out.println("java=" + System.getProperty("java.version") + " 目标=" + host + ":" + port
        + (implicitTls ? " 隐式TLS" : " STARTTLS"));

    try (Socket raw = new Socket()) {
      raw.connect(new java.net.InetSocketAddress(host, port), 10000);
      raw.setSoTimeout(15000);
      Socket socket = raw;
      if (implicitTls) {
        SSLSocket tls = (SSLSocket) ((SSLSocketFactory) SSLSocketFactory.getDefault())
            .createSocket(raw, host, port, true);
        tls.startHandshake();
        socket = tls;
        System.out.println("TLS 已建立：" + tls.getSession().getProtocol());
      }
      in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII));
      out = socket.getOutputStream();

      expect("连接", read(), "220");
      String ehlo = line("EHLO smtp-probe.local");
      expect("EHLO", ehlo, "250");

      if (!implicitTls) {
        if (!ehlo.toUpperCase().contains("STARTTLS")) fail("服务器未通告 STARTTLS，若服务商只给 465，请用 -port 465");
        expect("STARTTLS", line("STARTTLS"), "220");
        SSLSocket tls = (SSLSocket) ((SSLSocketFactory) SSLSocketFactory.getDefault())
            .createSocket(socket, host, port, true);
        tls.startHandshake();
        in = new BufferedReader(new InputStreamReader(tls.getInputStream(), StandardCharsets.US_ASCII));
        out = tls.getOutputStream();
        System.out.println("TLS 已建立：" + tls.getSession().getProtocol());
        expect("EHLO(加密后)", line("EHLO smtp-probe.local"), "250");
      }

      String auth = line("AUTH LOGIN");
      expect("AUTH LOGIN", auth, "334");
      expect("用户名", line(b64(user)), "334");
      String authResult = line(b64(pass));
      if (!authResult.startsWith("235")) {
        fail("认证失败：" + authResult + "\n  常见原因：用了邮箱登录密码而不是授权码 / 未开启 SMTP 服务 / 授权码已失效");
      }
      System.out.println("认证通过");

      expect("MAIL FROM", line("MAIL FROM:<" + from + ">"), "250");
      String rcpt = line("RCPT TO:<" + to + ">");
      if (!rcpt.startsWith("250") && !rcpt.startsWith("251")) fail("收件人被拒绝：" + rcpt);
      expect("DATA", line("DATA"), "354");
      String body = "SMTP 自检邮件：收到说明 SMTP 参数可用。时间 " + java.time.LocalDateTime.now();
      String encoded = Base64.getMimeEncoder(76, "\r\n".getBytes())
          .encodeToString(body.getBytes(StandardCharsets.UTF_8));
      write("From: " + from + "\r\n"
          + "To: " + to + "\r\n"
          + "Subject: SMTP 自检 " + java.time.LocalTime.now().withNano(0) + "\r\n"
          + "MIME-Version: 1.0\r\n"
          + "Content-Type: text/plain; charset=UTF-8\r\n"
          + "Content-Transfer-Encoding: base64\r\n"
          + "\r\n"
          + encoded + "\r\n");
      expect("投递", line("."), "250");
      System.out.println("成功：邮件已投递给 " + host + "，请查收 " + to + " 的收件箱与垃圾邮件。");
      line("QUIT");
      socket.close();
    } catch (IOException e) {
      fail("网络异常：" + e);
    }
  }

  /**
   * 打印 SMTP 探测程序所需参数和运行方式。
   *
   * @param reason 管理员操作原因或风险解释
   */
  private static void usage(String reason) { // 输出 SMTP 自检程序参数用法并退出。
    System.err.println(reason + "\n用法：java scripts/SmtpProbe.java -host smtp.qq.com -port 587 -user 你@qq.com [-to 收件人] [-pass 授权码]");
    System.exit(2);
  }

  /**
   * 输出 SMTP 探测失败原因并按程序约定终止本次检查。
   *
   * @param message 对外或日志使用的错误说明
   */
  private static void fail(String message) { // 输出 SMTP 自检失败原因并退出。
    System.err.println("失败：" + message);
    System.exit(1);
  }

  /**
   * 将 SMTP 认证所需文本转换为 Base64 编码，供认证命令发送。
   *
   * @param s 待解析或摘要计算的字符串
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   */
  private static String b64(String s) { // 将认证文本编码为 Base64。
    return Base64.getEncoder().encodeToString(s.getBytes(StandardCharsets.UTF_8));
  }

  /**
   * 将错误状态、业务错误码、说明及追踪标识写入 HTTP JSON 响应。
   *
   * @param text 待解析、展示或校验的文本
   * @throws IOException 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  private static void write(String text) throws IOException { // 向 SMTP 连接写入文本并刷新输出流。
    out.write(text.getBytes(StandardCharsets.UTF_8));
    out.flush();
  }

  /**
   * 发送一行命令，返回服务器完整应答（多行应答按空格拼接）。
   * 向服务器发送一条 SMTP 命令并读取响应，日志按实现隐藏敏感内容。
   *
   * @param command 后台任务命令或需发送的命令文本
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   * @throws IOException 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  private static String line(String command) throws IOException { // 发送 SMTP 命令并读取服务器响应。
    write(command + "\r\n");
    String reply = read();
    String head = command.length() > 40 ? command.substring(0, 12) + "...(已隐藏)" : command;
    System.out.println("  >> " + head);
    System.out.println("  << " + reply.replace("\r\n", " | "));
    return reply;
  }

  /**
   * 读取 SMTP 单行或多行响应，连接提前关闭时抛出 I/O 异常。
   *
   * @return 本方法生成或读取的字符串，具体为方法说明中的标识、文本、凭证或摘要
   * @throws IOException 当当前步骤的解析、I/O 或依赖调用失败且未在方法内处理时抛出
   */
  private static String read() throws IOException { // 读取 SMTP 单行或多行响应。
    StringBuilder sb = new StringBuilder();
    String line;
    while ((line = in.readLine()) != null) {
      sb.append(line).append("\r\n");
      if (line.length() < 4 || line.charAt(3) != '-') break;
    }
    if (sb.length() == 0) throw new IOException("连接被对端关闭（可能被网络或安全软件阻断）");
    return sb.toString();
  }

  /**
   * 核对 SMTP 响应状态码，不符合当前阶段预期时报告失败。
   *
   * @param stage SMTP 检查所处阶段
   * @param reply SMTP 服务器响应文本
   * @param code 业务错误码或待验证编码
   */
  private static void expect(String stage, String reply, String code) { // 核对当前 SMTP 阶段的服务器响应码。
    if (!reply.startsWith(code)) fail(stage + " 期望 " + code + "，实际：" + reply.trim());
  }
}
