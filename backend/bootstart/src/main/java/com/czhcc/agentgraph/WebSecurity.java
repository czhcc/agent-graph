package com.czhcc.agentgraph;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.security.Principal;

@RestController
class WebSecurity {
    record Session(String username, String csrf) {}

    @Bean
    InMemoryUserDetailsManager users(@Value("${agent.admin-password}") String password) {
        if (password.isBlank()) throw new IllegalArgumentException("管理员密码不能为空");
        return new InMemoryUserDetailsManager(User.withUsername("admin").roles("ADMIN")
                .password("{bcrypt}" + new BCryptPasswordEncoder().encode(password)).build());
    }

    @Bean
    SecurityFilterChain apiSecurity(HttpSecurity http) throws Exception {
        return http.authorizeHttpRequests(rules -> rules.requestMatchers("/api/session").permitAll()
                        .anyRequest().authenticated())
                .requestCache(cache -> cache.disable())
                .exceptionHandling(errors -> errors.authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
                .formLogin(form -> form.loginProcessingUrl("/api/login")
                        .successHandler((req, res, auth) -> res.setStatus(204))
                        .failureHandler((req, res, ex) -> res.setStatus(401)))
                .logout(logout -> logout.logoutUrl("/api/logout")
                        .logoutSuccessHandler((req, res, auth) -> res.setStatus(204)))
                .build();
    }

    @GetMapping("/api/session")
    Session session(Principal principal, CsrfToken csrf) {
        return new Session(principal == null ? null : principal.getName(), csrf.getToken());
    }
}
