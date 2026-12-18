package com.apiflow.mock;

import jakarta.servlet.http.*;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import java.util.concurrent.Semaphore;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.bind.annotation.*;

@RestController
public class MockRuntimeController {

  final MockStore store;
  final Semaphore permits = new Semaphore(64);

  public MockRuntimeController(MockStore store) {
    this.store = store;
  }

  @RequestMapping(
    value = { "/mock-api", "/mock-api/**" },
    method = {
      RequestMethod.GET,
      RequestMethod.POST,
      RequestMethod.PUT,
      RequestMethod.PATCH,
      RequestMethod.DELETE,
      RequestMethod.HEAD,
      RequestMethod.OPTIONS,
    }
  )
  public void call(
    HttpServletRequest request,
    HttpServletResponse response
  ) throws Exception {
    long start = System.nanoTime();
    String trace = UUID.randomUUID().toString();
    response.setHeader("X-Mock-Trace-Id", trace);
    response.setHeader("Content-Security-Policy", "sandbox");
    if (!permits.tryAcquire()) {
      response.setStatus(429);
      response.setContentType("application/json");
      response.getWriter().write("{\"error\":\"Mock 并发已达上限\"}");
      return;
    }
    Long endpointId = null,
      ruleId = null;
    String error = "";
    Map<String, Object> query = new LinkedHashMap<>(),
      headers = new LinkedHashMap<>();
    Object body = null;
    Map<String, Object> responseLog = new LinkedHashMap<>();
    String path = "/";
    try {
      if (request.getHeader("Origin") != null) {
        response.setHeader("Access-Control-Allow-Origin", "*");
        response.setHeader("Access-Control-Expose-Headers", "X-Mock-Trace-Id");
      }
      if (
        request.getMethod().equals("OPTIONS") &&
        request.getHeader("Access-Control-Request-Method") != null
      ) {
        response.setHeader(
          "Access-Control-Allow-Methods",
          "GET,POST,PUT,PATCH,DELETE,HEAD,OPTIONS"
        );
        String requested = request.getHeader("Access-Control-Request-Headers");
        if (
          requested != null && requested.matches("[a-zA-Z0-9_, -]{0,1000}")
        ) response.setHeader("Access-Control-Allow-Headers", requested);
        response.setStatus(204);
        return;
      }
      String prefix = request.getContextPath() + "/mock-api";
      String raw = request.getRequestURI().substring(prefix.length());
      path = raw.isEmpty()
        ? "/"
        : java.net.URLDecoder.decode(
            raw.replace("+", "%2B"),
            StandardCharsets.UTF_8
          );
      path = Matcher.path(path);
      String rawQuery = request.getQueryString();
      if (rawQuery != null) for (String pair : rawQuery.split("&")) {
        String[] parts = pair.split("=", 2);
        String name = java.net.URLDecoder.decode(
          parts[0],
          StandardCharsets.UTF_8
        );
        String value = java.net.URLDecoder.decode(
          parts.length > 1 ? parts[1] : "",
          StandardCharsets.UTF_8
        );
        Object previous = query.get(name);
        if (previous == null) query.put(name, value);
        else if (previous instanceof List<?> values) {
          var all = new ArrayList<Object>(values);
          all.add(value);
          query.put(name, all);
        } else query.put(name, new ArrayList<>(List.of(previous, value)));
      }
      Collections.list(request.getHeaderNames()).forEach(k ->
        headers.put(k, request.getHeader(k))
      );
      byte[] bytes = request.getInputStream().readNBytes(65537);
      if (bytes.length > 65536) {
        response.setStatus(413);
        error = "Mock 请求正文最多64KiB";
        return;
      }
      if (bytes.length > 0) {
        String text = new String(bytes, StandardCharsets.UTF_8);
        try {
          body = Json.M.readValue(text, Object.class);
        } catch (Exception ignored) {
          body = "[非 JSON 请求正文未记录]";
        }
      }
      var match = match(
        new Matcher.Input(request.getMethod(), path, query, headers, body)
      );
      if (match.endpoint() != null) endpointId = (
        (Number) match.endpoint().get("id")
      ).longValue();
      if (match.rule() == null) {
        response.setStatus(404);
        error =
          match.endpoint() == null
            ? "没有匹配的 Mock 接口"
            : "没有命中响应规则或默认规则";
        return;
      }
      var rule = match.rule();
      ruleId = ((Number) rule.get("id")).longValue();
      var config = Json.obj(rule.get("document"));
      responseLog.put("headers", config.get("headers"));
      String responseBody = Json.str(config.get("body"));
      try {
        responseLog.put("body", Json.M.readValue(responseBody, Object.class));
      } catch (Exception ignored) {
        responseLog.put("body", "[非 JSON 响应正文未记录]");
      }
      Thread.sleep(Json.num(config.get("delayMs"), 0));
      response.setStatus(Json.num(config.get("status"), 200));
      response.setContentType("application/json;charset=UTF-8");
      Json.obj(config.get("headers")).forEach((k, v) ->
        response.setHeader(k, Json.str(v))
      );
      if (
        !request.getMethod().equals("HEAD") &&
        response.getStatus() != 204 &&
        response.getStatus() != 304
      ) response.getWriter().write(Json.str(config.get("body")));
    } catch (IllegalArgumentException e) {
      response.setStatus(400);
      error = "请求路径或数据格式无效";
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      response.setStatus(503);
      error = "Mock 请求执行被中断";
    } catch (Exception e) {
      response.setStatus(500);
      error = "Mock 请求处理失败";
    } finally {
      try {
        if (!error.isEmpty()) {
          response.setContentType("application/json;charset=UTF-8");
          response
            .getWriter()
            .write(Json.write(Map.of("error", error, "traceId", trace)));
        }
        Map<String, Object> log = new LinkedHashMap<>();
        log.put("query", query);
        log.put("headers", headers);
        log.put("body", body);
        log.put("error", error);
        log.put("response", responseLog);
        store
          .jdbc()
          .update(
            "INSERT INTO mock_request_log(endpoint_id,rule_id,trace_id,method,path,status,duration_ms,document,created_at) VALUES(?,?,?,?,?,?,?,?,?)",
            endpointId,
            ruleId,
            trace,
            request.getMethod(),
            path,
            response.getStatus(),
            (System.nanoTime() - start) / 1000000,
            Json.write(Matcher.redact(log)),
            Timestamp.from(Instant.now())
          );
      } finally {
        permits.release();
      }
    }
  }

  Matcher.Match match(Matcher.Input input) {
    return Matcher.select(
      store.list("SELECT * FROM mock_endpoint"),
      store.list("SELECT * FROM mock_rule"),
      input
    );
  }

  @Scheduled(initialDelay = 60000, fixedDelay = 3600000)
  public void retain() {
    store
      .jdbc()
      .update(
        "DELETE FROM mock_request_log WHERE created_at<? LIMIT 1000",
        Timestamp.from(Instant.now().minus(Duration.ofDays(7)))
      );
  }
}
