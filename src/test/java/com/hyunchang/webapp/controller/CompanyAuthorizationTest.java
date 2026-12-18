package com.hyunchang.webapp.controller;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.hyunchang.webapp.dto.CompanyDtos.Create;
import com.hyunchang.webapp.service.CompanyService;
import java.util.List;
import org.junit.jupiter.api.*;
import org.springframework.context.annotation.*;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.*;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

class CompanyAuthorizationTest {
    @Configuration
    @EnableMethodSecurity
    static class Fixture {
        @Bean
        CompanyService service() {
            return mock(CompanyService.class);
        }

        @Bean
        CompanyController controller(CompanyService s) {
            return new CompanyController(s);
        }
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    void login(String role) {
        SecurityContextHolder.getContext()
                .setAuthentication(
                        new UsernamePasswordAuthenticationToken(
                                "current-owner",
                                "unused",
                                List.of(new SimpleGrantedAuthority("ROLE_" + role))));
    }

    @Test
    void adminOnlyAndOwnerIsTakenFromAuthentication() {
        try (var context = new AnnotationConfigApplicationContext(Fixture.class)) {
            var controller = context.getBean(CompanyController.class);
            var service = context.getBean(CompanyService.class);
            assertThrows(AuthenticationCredentialsNotFoundException.class, controller::view);
            login("USER");
            assertThrows(AccessDeniedException.class, controller::view);
            verifyNoInteractions(service);
            login("ADMIN");
            controller.view();
            var request = new Create("Title", "Brief");
            controller.create(request);
            verify(service).view("current-owner");
            verify(service).create("current-owner", request);
        }
    }
}
