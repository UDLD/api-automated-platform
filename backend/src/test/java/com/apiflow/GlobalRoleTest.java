package com.apiflow;

import static org.junit.jupiter.api.Assertions.*;

import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.*;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;

@SpringBootTest(
  properties = {
    "spring.datasource.url=jdbc:h2:mem:integration;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
    "spring.datasource.username=sa",
    "spring.datasource.password=",
    "platform.password=test-password",
    "platform.secret-key=test-encryption-key-with-more-than-32-characters",
    "platform.allowed-hosts=localhost",
    "platform.worker-enabled=false",
  }
)
class GlobalRoleTest {

  @Autowired
  Accounts accounts;

  @Autowired
  Access access;

  @Autowired
  MemberController members;

  @Autowired
  AccessInterceptor routes;

  @AfterEach
  void clear() {
    SecurityContextHolder.clearContext();
  }

  void login(String username) {
    SecurityContextHolder.getContext().setAuthentication(
      UsernamePasswordAuthenticationToken.authenticated(username, "", List.of())
    );
  }

  Account account(String role) {
    Account a = new Account();
    a.username = "roles_" + UUID.randomUUID().toString().replace("-", "");
    a.role = role;
    a.passwordHash = "{noop}unused-password";
    return accounts.saveAndFlush(a);
  }

  HandlerInterceptor interceptor() {
    class Registry extends InterceptorRegistry {

      public HandlerInterceptor first() {
        return (HandlerInterceptor) getInterceptors().getFirst();
      }
    }
    Registry registry = new Registry();
    routes.addInterceptors(registry);
    // Registry wraps path-configured interceptors.
    return (
      (org.springframework.web.servlet.handler.MappedInterceptor) registry.first()
    ).getInterceptor();
  }

  void route(String method, String path, boolean allowed) throws Exception {
    MockHttpServletRequest request = new MockHttpServletRequest(
      method,
      "/api/v1" + path
    );
    if (allowed) assertTrue(
      interceptor().preHandle(request, new MockHttpServletResponse(), this)
    );
    else assertThrows(AccessDeniedException.class, () ->
      interceptor().preHandle(request, new MockHttpServletResponse(), this)
    );
  }

  @Test
  void viewerReadsEveryProjectAndHistoryButCannotWrite() throws Exception {
    login(account("VIEWER").username);
    for (String path : List.of(
      "/projects",
      "/projects/1/environments",
      "/apis",
      "/scenarios",
      "/inspection-jobs",
      "/runs",
      "/runs/1",
      "/step-runs/1/payload"
    ))
      route("GET", path, true);
    assertTrue(access.canRead(98765L));
    assertTrue(access.owns("other-owner"));
    access.checkJob(new InspectionJob());
    access.checkRun(new Run());
    for (String path : List.of(
      "/projects",
      "/projects/1/apis",
      "/projects/1/environments/2",
      "/scenarios/1/runs",
      "/inspection-jobs/1/pause",
      "/runs/1/cancel",
      "/runs/1/rerun"
    ))
      route("POST", path, false);
    route("GET", "/members", false);
  }

  @Test
  void editorWritesAcrossProjectsButCannotManageProjectsOrMembers() throws Exception {
    login(account("EDITOR").username);
    for (String path : List.of(
      "/projects/1/apis",
      "/projects/2/scenarios",
      "/inspection-jobs",
      "/inspection-jobs/1/enable",
      "/scenarios/1/runs",
      "/runs/1/cancel",
      "/runs/1/rerun"
    ))
      route("POST", path, true);
    route("DELETE", "/projects/1", false);
    route("PUT", "/projects/2/environments/3", false);
    route("GET", "/members", false);
    route("POST", "/members", false);
    access.checkExecuteAs(98765L, access.username());
  }

  @Test
  void projectAdminManagesAllProjectsButNotMembers() throws Exception {
    login(account("PROJECT_ADMIN").username);
    route("POST", "/projects", true);
    route("PATCH", "/projects/123", true);
    route("PUT", "/projects/456/environments/789", true);
    route("DELETE", "/projects/123", true);
    route("GET", "/members", false);
  }

  @Test
  void roleChangesAndDisablingTakeEffectWithoutLoggingInAgain() {
    Account a = account("EDITOR");
    login(a.username);
    access.requireEdit();
    a.role = "VIEWER";
    a = accounts.saveAndFlush(a);
    assertThrows(AccessDeniedException.class, access::requireEdit);
    access.requireRead();
    a.enabled = false;
    accounts.saveAndFlush(a);
    assertThrows(AccessDeniedException.class, access::requireRead);
    assertThrows(AccessDeniedException.class, () ->
      access.checkExecuteAs(1L, access.username())
    );
  }

  @Test
  void adminManagesGlobalAccountsAndProtectsOwnRole() throws Exception {
    Account admin = account("ADMIN");
    login(admin.username);
    route("POST", "/members", true);
    @SuppressWarnings("unchecked")
    Map<String, Object> created = (Map<String, Object>) members.create(
      Map.of(
        "username",
        "created_" + System.nanoTime(),
        "password",
        "strong-test-password",
        "role",
        "PROJECT_ADMIN"
      )
    );
    assertEquals("PROJECT_ADMIN", created.get("role"));
    assertFalse(created.containsKey("passwordHash"));
    Account saved = accounts
      .findById(((Number) created.get("id")).longValue())
      .orElseThrow();
    assertTrue(saved.passwordHash.startsWith("{bcrypt}"));
    members.update(
      saved.id,
      Map.of("version", saved.version, "role", "VIEWER", "enabled", false)
    );
    assertFalse(accounts.findById(saved.id).orElseThrow().enabled);
    assertThrows(IllegalArgumentException.class, () ->
      members.update(
        admin.id,
        Map.of("version", admin.version, "role", "EDITOR")
      )
    );
    assertThrows(IllegalArgumentException.class, () ->
      members.create(
        Map.of(
          "username",
          access.bootstrapAdmin(),
          "password",
          "strong-test-password",
          "role",
          "ADMIN"
        )
      )
    );
  }
}
