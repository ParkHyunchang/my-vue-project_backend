package com.hyunchang.webapp.controller;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.hyunchang.webapp.dto.CompanyDeliveryDtos.Approval;
import com.hyunchang.webapp.service.CompanyDeliveryService;
import java.util.List;
import org.junit.jupiter.api.*;
import org.springframework.context.annotation.*;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

class CompanyDeliveryAuthorizationTest {
    @Configuration
    @EnableMethodSecurity
    static class Fixture {
        @Bean
        CompanyDeliveryService service() {
            return mock(CompanyDeliveryService.class);
        }

        @Bean
        CompanyDeliveryController admin(CompanyDeliveryService s) {
            return new CompanyDeliveryController(s);
        }

        @Bean
        CompanyWorkerController worker(CompanyDeliveryService s) {
            return new CompanyWorkerController(s);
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
                                "fixed-owner",
                                null,
                                List.of(new SimpleGrantedAuthority("ROLE_" + role))));
    }

    @Test
    void workerCannotApproveAndBrowserAdminCannotClaim() {
        try (var c = new AnnotationConfigApplicationContext(Fixture.class)) {
            var admin = c.getBean(CompanyDeliveryController.class);
            var worker = c.getBean(CompanyWorkerController.class);
            var service = c.getBean(CompanyDeliveryService.class);
            login("USER");
            assertThrows(AccessDeniedException.class, () -> admin.get(1L));
            assertThrows(AccessDeniedException.class, worker::claim);
            login("COMPANY_WORKER");
            assertThrows(
                    AccessDeniedException.class,
                    () -> admin.approve(1L, new Approval(0L, "review-market", true)));
            worker.claim();
            verify(service).claim("fixed-owner");
            login("ADMIN");
            assertThrows(AccessDeniedException.class, worker::claim);
            admin.approve(1L, new Approval(0L, "review-market", true));
            verify(service).approve("fixed-owner", 1L, new Approval(0L, "review-market", true));
        }
    }
}
