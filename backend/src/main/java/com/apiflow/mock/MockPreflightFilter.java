package com.apiflow.mock;

import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** Handle Mock CORS before MVC substitutes its generic preflight handler. */
@Component
@Order(0)
public class MockPreflightFilter extends OncePerRequestFilter {

  private final MockRuntimeController runtime;

  public MockPreflightFilter(MockRuntimeController runtime) {
    this.runtime = runtime;
  }

  @Override
  protected void doFilterInternal(
    HttpServletRequest request,
    HttpServletResponse response,
    FilterChain chain
  ) throws IOException, ServletException {
    String path = request
      .getRequestURI()
      .substring(request.getContextPath().length());
    if (
      request.getMethod().equals("OPTIONS") &&
      request.getHeader("Access-Control-Request-Method") != null &&
      (path.equals("/mock-api") || path.startsWith("/mock-api/"))
    ) {
      try {
        runtime.call(request, response);
      } catch (Exception e) {
        throw new ServletException(e);
      }
      return;
    }
    chain.doFilter(request, response);
  }
}
