package com.apiflow;

import jakarta.servlet.http.*;
import java.util.*;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.*;
import org.springframework.web.servlet.config.annotation.*;

@Configuration
public class AccessInterceptor implements WebMvcConfigurer {

  private final Access access;
  private final Audits audits;

  public AccessInterceptor(Access access, Audits audits) {
    this.access = access;
    this.audits = audits;
  }

  @Override
  public void addInterceptors(InterceptorRegistry registry) {
    registry
      .addInterceptor(
        new HandlerInterceptor() {
          public boolean preHandle(
            HttpServletRequest req,
            HttpServletResponse res,
            Object handler
          ) {
            String[] p = req
              .getRequestURI()
              .replaceFirst("^/api/v1/", "")
              .split("/");
            String root = p[0];
            if (Set.of("csrf", "login", "logout").contains(root)) return true;
            if (
              root.equals("projects") && p.length > 2 && p[2].equals("members")
            ) throw new NoSuchElementException("成员权限已改为全局管理");
            boolean write = !Set.of("GET", "HEAD", "OPTIONS").contains(
              req.getMethod()
            );
            if (root.equals("members")) access.requireAdmin();
            else if (
              root.equals("mock") &&
              Set.of(
                "/api/v1/mock/preview",
                "/api/v1/mock/parse-curl"
              ).contains(req.getRequestURI())
            ) access.requireRead();
            else if (!write || root.equals("schedules")) access.requireRead();
            else if (
              root.equals("projects") &&
              (p.length <= 2 || (p.length > 2 && p[2].equals("environments")))
            ) access.requireProjectAdmin();
            else access.requireEdit();
            return true;
          }

          public void afterCompletion(
            HttpServletRequest req,
            HttpServletResponse res,
            Object handler,
            Exception ex
          ) {
            if (
              !Set.of("GET", "HEAD", "OPTIONS").contains(req.getMethod()) &&
              res.getStatus() < 400
            ) {
              Audit a = new Audit();
              a.username =
                req.getUserPrincipal() == null
                  ? "anonymous"
                  : req.getUserPrincipal().getName();
              a.action = req.getMethod();
              a.resource = req.getRequestURI();
              audits.save(a);
            }
          }
        }
      )
      .addPathPatterns("/api/v1/**");
  }
}
