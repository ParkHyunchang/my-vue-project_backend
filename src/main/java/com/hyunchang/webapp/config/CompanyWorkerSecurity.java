package com.hyunchang.webapp.config;

import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.*;
import org.springframework.core.annotation.Order;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.filter.OncePerRequestFilter;

@Configuration
public class CompanyWorkerSecurity {
    @Bean
    @Order(1)
    SecurityFilterChain companyWorkerChain(
            HttpSecurity http,
            @Value("${COMPANY_WORKER_TOKEN:}") String token,
            @Value("${COMPANY_WORKER_OWNER:}") String owner)
            throws Exception {
        return http.securityMatcher("/api/company-worker/**")
                .csrf(c -> c.disable())
                .cors(c -> c.disable())
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(a -> a.anyRequest().hasRole("COMPANY_WORKER"))
                .addFilterBefore(
                        new WorkerFilter(token, owner), UsernamePasswordAuthenticationFilter.class)
                .build();
    }

    public static final class WorkerFilter extends OncePerRequestFilter {
        private final String token, owner;

        public WorkerFilter(String token, String owner) {
            this.token = token;
            this.owner = owner;
        }

        @Override
        protected void doFilterInternal(
                HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws ServletException, IOException {
            String header = request.getHeader("Authorization");
            if (token == null
                    || token.length() < 32
                    || owner == null
                    || owner.isBlank()
                    || header == null
                    || !header.startsWith("Bearer ")
                    || !MessageDigest.isEqual(
                            token.getBytes(StandardCharsets.UTF_8),
                            header.substring(7).getBytes(StandardCharsets.UTF_8))) {
                response.setStatus(401);
                response.setHeader("Cache-Control", "no-store");
                return;
            }
            var context = SecurityContextHolder.createEmptyContext();
            context.setAuthentication(
                    new UsernamePasswordAuthenticationToken(
                            owner,
                            null,
                            List.of(new SimpleGrantedAuthority("ROLE_COMPANY_WORKER"))));
            SecurityContextHolder.setContext(context);
            try {
                chain.doFilter(request, response);
            } finally {
                SecurityContextHolder.clearContext();
            }
        }
    }
}
