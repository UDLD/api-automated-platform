package com.apiflow;

import java.util.*;

/** Parses a deliberately limited curl grammar; never invokes a shell. */
public final class AuthCurl {

  public record Request(
    String method,
    String url,
    Map<String, String> headers,
    String body
  ) {}

  public static Request parse(String curl) {
    if (curl.length() > 65536) throw new IllegalArgumentException(
      "认证 Curl 超过 64KiB"
    );
    List<String> args = words(curl);
    if (
      args.isEmpty() || !args.getFirst().equals("curl")
    ) throw new IllegalArgumentException("认证模板必须以 curl 开头");
    String method = null,
      url = null,
      body = null;
    Map<String, String> headers = new LinkedHashMap<>();
    for (int i = 1; i < args.size(); i++) {
      String flag = args.get(i);
      if (
        Set.of(
          "--url",
          "-X",
          "--request",
          "-H",
          "--header",
          "-d",
          "--data",
          "--data-raw",
          "--data-binary"
        ).contains(flag)
      ) {
        if (++i >= args.size()) throw new IllegalArgumentException(
          "Curl 参数缺少值"
        );
        String value = args.get(i);
        switch (flag) {
          case "--url" -> url = value;
          case "-X", "--request" -> method = value.toUpperCase(Locale.ROOT);
          case "-H", "--header" -> {
            int colon = value.indexOf(':');
            if (colon < 1) throw new IllegalArgumentException(
              "Curl Header 格式错误"
            );
            String name = value.substring(0, colon).trim();
            validateHeader(name, value.substring(colon + 1).trim());
            headers.put(name, value.substring(colon + 1).trim());
          }
          default -> {
            if (value.startsWith("@")) throw new IllegalArgumentException(
              "不支持读取 Curl 本地文件"
            );
            if (body != null) throw new IllegalArgumentException(
              "仅支持一段 Curl 请求体"
            );
            body = value;
          }
        }
      } else if (
        flag.equals("-s") ||
        flag.equals("--silent") ||
        flag.equals("--show-error")
      ) {
      } else if (!flag.startsWith("-") && url == null) url = flag;
      else throw new IllegalArgumentException(
        "不支持该 Curl 参数；仅支持 URL、方法、Header 和内联请求体"
      );
    }
    if (url == null) throw new IllegalArgumentException("Curl 缺少 URL");
    if (method == null) method = body == null ? "GET" : "POST";
    if (
      !Set.of(
        "GET",
        "POST",
        "PUT",
        "PATCH",
        "DELETE",
        "HEAD",
        "OPTIONS"
      ).contains(method)
    ) throw new IllegalArgumentException("认证 HTTP 方法无效");
    if (
      body != null &&
      headers
        .keySet()
        .stream()
        .noneMatch(k -> k.equalsIgnoreCase("Content-Type"))
    ) headers.put("Content-Type", "application/x-www-form-urlencoded");
    return new Request(method, url, headers, body);
  }

  public static void validateHeader(String name, String value) {
    if (
      !name.matches("[!#$%&'*+.^_`|~0-9A-Za-z-]+") ||
      value.contains("\r") ||
      value.contains("\n")
    ) throw new IllegalArgumentException("认证 Header 名称或值无效");
  }

  static List<String> words(String text) {
    List<String> out = new ArrayList<>();
    StringBuilder token = new StringBuilder();
    char quote = 0;
    boolean started = false;
    for (int i = 0; i < text.length(); i++) {
      char c = text.charAt(i);
      if (c == '\\' && quote != '\'') {
        if (++i >= text.length()) throw new IllegalArgumentException(
          "Curl 转义未结束"
        );
        char next = text.charAt(i);
        if (next == '\n') continue;
        if (
          quote == '"' &&
          next != '"' &&
          next != '\\' &&
          next != '$' &&
          next != '`'
        ) token.append('\\');
        token.append(next);
        started = true;
        continue;
      }
      if (quote != 0) {
        if (c == quote) quote = 0;
        else token.append(c);
        started = true;
      } else if (c == '\'' || c == '"') {
        quote = c;
        started = true;
      } else if (Character.isWhitespace(c)) {
        if (started) {
          out.add(token.toString());
          token.setLength(0);
          started = false;
        }
      } else {
        token.append(c);
        started = true;
      }
    }
    if (quote != 0) throw new IllegalArgumentException("Curl 引号未闭合");
    if (started) out.add(token.toString());
    return out;
  }
}
