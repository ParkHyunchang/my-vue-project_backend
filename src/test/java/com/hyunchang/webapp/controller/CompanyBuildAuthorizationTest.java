package com.hyunchang.webapp.controller;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.hyunchang.webapp.dto.CompanyBuildDtos.Action;
import com.hyunchang.webapp.service.CompanyBuildStore;
import java.util.List;
import org.junit.jupiter.api.*;
import org.springframework.context.annotation.*;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

class CompanyBuildAuthorizationTest {
    @Configuration
    @EnableMethodSecurity
    static class Fixture {
        @Bean
        CompanyBuildStore store() {
            return mock(CompanyBuildStore.class);
        }

        @Bean
        CompanyBuildController admin(CompanyBuildStore s) {
            return new CompanyBuildController(s);
        }

        @Bean
        CompanyBuildWorkerController worker(CompanyBuildStore s) {
            return new CompanyBuildWorkerController(s);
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
                                "owner",
                                null,
                                List.of(new SimpleGrantedAuthority("ROLE_" + role))));
    }

    @Test
    void rolesCannotCrossApprovalAndPublicationBoundaries() {
        try (var c = new AnnotationConfigApplicationContext(Fixture.class)) {
            var admin = c.getBean(CompanyBuildController.class);
            var worker = c.getBean(CompanyBuildWorkerController.class);
            var store = c.getBean(CompanyBuildStore.class);
            login("USER");
            assertThrows(AccessDeniedException.class, () -> admin.view(1L));
            assertThrows(AccessDeniedException.class, worker::list);
            login("COMPANY_WORKER");
            assertThrows(
                    AccessDeniedException.class,
                    () -> admin.action(1L, new Action("START", 0L, "tools", true, null)));
            worker.list();
            verify(store).manifests("owner");
            login("ADMIN");
            assertThrows(AccessDeniedException.class, worker::list);
            admin.action(1L, new Action("START", 0L, "tools", true, null));
            verify(store).action("owner", 1L, new Action("START", 0L, "tools", true, null));
        }
    }
}
