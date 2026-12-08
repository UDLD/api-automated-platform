package com.apiflow;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

@Component
public class Access {

  private final Accounts accounts;
  private final String adminName;

  public Access(
    Accounts accounts,
    @org.springframework.beans.factory.annotation.Value(
      "${platform.username}"
    ) String adminName
  ) {
    this.accounts = accounts;
    this.adminName = adminName;
  }

  public String bootstrapAdmin() {
    return adminName;
  }

  public String username() {
    var auth = SecurityContextHolder.getContext().getAuthentication();
    return auth == null ? adminName : auth.getName();
  }

  public GlobalRole roleAs(String actor) {
    if (adminName.equals(actor)) return GlobalRole.ADMIN;
    Account a = accounts
      .findByUsername(actor)
      .filter(account -> account.enabled)
      .orElseThrow(() -> new AccessDeniedException("账号不存在或已禁用"));
    return GlobalRole.parse(a.role);
  }

  public GlobalRole role() {
    return roleAs(username());
  }

  public boolean admin() {
    try {
      return role() == GlobalRole.ADMIN;
    } catch (AccessDeniedException e) {
      return false;
    }
  }

  public void requireRead() {
    role();
  }

  public void requireEdit() {
    if (!role().edits()) throw new AccessDeniedException(
      "当前账号只有查看权限"
    );
  }

  public void requireProjectAdmin() {
    if (!role().managesProjects()) throw new AccessDeniedException(
      "需要项目管理员或 Admin 权限"
    );
  }

  public void requireAdmin() {
    if (!admin()) throw new AccessDeniedException("仅 Admin 可管理成员与角色");
  }

  public void checkReadAs(Long project, String actor) {
    roleAs(actor);
  }

  public void checkExecuteAs(Long project, String actor) {
    if (!roleAs(actor).edits()) throw new AccessDeniedException(
      "当前账号没有执行权限"
    );
  }

  public boolean owns(String owner) {
    try {
      requireRead();
      return true;
    } catch (AccessDeniedException e) {
      return false;
    }
  }

  public void checkJob(InspectionJob job) {
    requireRead();
  }

  public void checkRun(Run run) {
    requireRead();
  }

  public boolean canRead(Long project) {
    try {
      requireRead();
      return true;
    } catch (AccessDeniedException e) {
      return false;
    }
  }

  public void check(Long project, boolean write, boolean manage) {
    if (manage) requireProjectAdmin();
    else if (write) requireEdit();
    else requireRead();
  }
}
