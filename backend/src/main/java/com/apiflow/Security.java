package com.apiflow;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.*;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.userdetails.*;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;

@Configuration
public class Security {

  @Bean
  UserDetailsService users(
    @Value("${platform.username}") String user,
    @Value("${platform.password}") String password,
    Accounts accounts
  ) {
    if (password.isBlank()) throw new IllegalStateException(
      "必须设置 ADMIN_PASSWORD"
    );
    String hash = "{bcrypt}" + new BCryptPasswordEncoder().encode(password);
    return name -> {
      if (name.equals(user)) return User.withUsername(user)
        .password(hash)
        .roles("ADMIN")
        .build();
      Account a = accounts
        .findByUsername(name)
        .orElseThrow(() -> new UsernameNotFoundException("账号不存在"));
      return User.withUsername(a.username)
        .password(a.passwordHash)
        .roles(GlobalRole.parse(a.role).name())
        .disabled(!a.enabled)
        .build();
    };
  }

  @Bean
  SecurityFilterChain chain(HttpSecurity http) throws Exception {
    return http
      .authorizeHttpRequests(a ->
        a
          .requestMatchers(
            "/api/v1/csrf",
            "/api/v1/login",
            "/error",
            "/mock-api",
            "/mock-api/**"
          )
          .permitAll()
          .anyRequest()
          .authenticated()
      )
      .csrf(c ->
        c
          .csrfTokenRepository(CookieCsrfTokenRepository.withHttpOnlyFalse())
          .ignoringRequestMatchers("/mock-api", "/mock-api/**")
      )
      .formLogin(f ->
        f
          .loginProcessingUrl("/api/v1/login")
          .successHandler((q, r, a) -> {
            r.setContentType("application/json");
            r.getWriter().write("{\"ok\":true}");
          })
          .failureHandler((q, r, e) -> r.sendError(401))
      )
      .logout(l ->
        l
          .logoutUrl("/api/v1/logout")
          .logoutSuccessHandler((q, r, a) -> r.setStatus(204))
      )
      .exceptionHandling(e ->
        e.authenticationEntryPoint((q, r, x) -> r.sendError(401))
      )
      .build();
  }
}
