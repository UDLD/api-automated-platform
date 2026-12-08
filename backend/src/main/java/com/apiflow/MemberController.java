package com.apiflow;

import java.util.*;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/members")
public class MemberController {

  private final Accounts accounts;
  private final Access access;

  public MemberController(Accounts a, Access access) {
    accounts = a;
    this.access = access;
  }

  private Map<String, Object> view(Account a) {
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("id", a.id);
    out.put("username", a.username);
    out.put("role", a.role);
    out.put("enabled", a.enabled);
    out.put("version", a.version);
    out.put("builtIn", false);
    return out;
  }

  @GetMapping
  public Object list() {
    access.requireAdmin();
    List<Map<String, Object>> out = new ArrayList<>();
    Map<String, Object> root = new LinkedHashMap<>();
    root.put("id", "builtin");
    root.put("username", access.bootstrapAdmin());
    root.put("role", "ADMIN");
    root.put("enabled", true);
    root.put("version", null);
    root.put("builtIn", true);
    out.add(root);
    accounts
      .findAll()
      .stream()
      .filter(a -> !a.username.equals(access.bootstrapAdmin()))
      .sorted(Comparator.comparing(a -> a.id))
      .forEach(a -> out.add(view(a)));
    return out;
  }

  private String password(Object value) {
    String password = Json.str(value);
    if (
      password.length() < 12 || password.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 72
    ) throw new IllegalArgumentException("密码至少 12 字符，UTF-8 编码不超过 72 字节");
    return "{bcrypt}" + new BCryptPasswordEncoder().encode(password);
  }

  @PostMapping
  @Transactional
  public Object create(@RequestBody Map<String, Object> in) {
    access.requireAdmin();
    String username = Json.str(in.get("username")).trim();
    if (
      !username.matches("[a-zA-Z0-9_.-]{3,64}")
    ) throw new IllegalArgumentException(
      "用户名需为 3~64 位字母、数字、点、下划线或短横线"
    );
    if (
      username.equals(access.bootstrapAdmin())
    ) throw new IllegalArgumentException("内置 Admin 通过部署配置管理");
    if (
      accounts.findByUsername(username).isPresent()
    ) throw new IllegalArgumentException("账号已存在，请编辑已有账号");
    Account a = new Account();
    a.username = username;
    a.role = GlobalRole.parse(in.get("role")).name();
    a.passwordHash = password(in.get("password"));
    a.enabled = !Boolean.FALSE.equals(in.get("enabled"));
    return view(accounts.saveAndFlush(a));
  }

  @PatchMapping("/{id}")
  @Transactional
  public Object update(
    @PathVariable Long id,
    @RequestBody Map<String, Object> in
  ) {
    access.requireAdmin();
    Account a = accounts
      .findById(id)
      .orElseThrow(() -> new NoSuchElementException("账号不存在"));
    if (
      a.username.equals(access.bootstrapAdmin())
    ) throw new IllegalArgumentException("内置 Admin 通过部署配置管理");
    if (
      !Objects.equals(a.version, Long.valueOf(Json.str(in.get("version"))))
    ) throw new org.springframework.dao.OptimisticLockingFailureException(
      "账号已更新，请刷新后重试"
    );
    String role = in.containsKey("role")
      ? GlobalRole.parse(in.get("role")).name()
      : a.role;
    boolean enabled = in.containsKey("enabled")
      ? !Boolean.FALSE.equals(in.get("enabled"))
      : a.enabled;
    if (
      a.username.equals(access.username()) && (!enabled || !role.equals(a.role))
    ) throw new IllegalArgumentException(
      "不能禁用自己或修改自己的角色，请由其他 Admin 操作"
    );
    a.role = role;
    a.enabled = enabled;
    if (!Json.str(in.get("password")).isBlank()) a.passwordHash = password(
      in.get("password")
    );
    return view(accounts.saveAndFlush(a));
  }
}
