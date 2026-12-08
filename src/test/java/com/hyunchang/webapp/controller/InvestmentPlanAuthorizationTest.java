package com.hyunchang.webapp.controller;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.hyunchang.webapp.common.security.MenuAccessGuard;
import com.hyunchang.webapp.dto.InvestmentPlanDtos.StartRequest;
import com.hyunchang.webapp.service.InvestmentPlanService;
import java.util.List;
import org.junit.jupiter.api.*;
import org.springframework.context.annotation.*;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.*;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

class InvestmentPlanAuthorizationTest {
    @Configuration
    @EnableMethodSecurity
    static class Fixture {
        @Bean
        InvestmentPlanService service() {
            return mock(InvestmentPlanService.class);
        }

        @Bean
        MenuAccessGuard access() {
            return mock(MenuAccessGuard.class);
        }

        @Bean
        InvestmentPlanController controller(InvestmentPlanService s, MenuAccessGuard a) {
            return new InvestmentPlanController(s, a);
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
                                "owner-a",
                                "unused",
                                List.of(new SimpleGrantedAuthority("ROLE_" + role))));
    }

    @Test
    void requiresAdminAndMenuAndForcesAuthenticatedOwner() {
        try (var context = new AnnotationConfigApplicationContext(Fixture.class)) {
            var controller = context.getBean(InvestmentPlanController.class);
            var service = context.getBean(InvestmentPlanService.class);
            var access = context.getBean(MenuAccessGuard.class);
            var request = new StartRequest("START_OBSERVATION_PLAN");
            assertThrows(
                    AuthenticationCredentialsNotFoundException.class,
                    () -> controller.diagnosis("US"));
            login("USER");
            assertThrows(AccessDeniedException.class, () -> controller.start("US", request));
            login("ADMIN");
            controller.start("US", request);
            verifyNoInteractions(service);
            when(access.hasAccess("/portfolio")).thenReturn(true);
            assertEquals("no-store", controller.view("US").getHeaders().getCacheControl());
            controller.start("US", request);
            verify(service).view("owner-a", "US");
            verify(service).start("owner-a", "US", request);
        }
    }
}
