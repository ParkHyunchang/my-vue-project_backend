package com.hyunchang.webapp.controller;

import static org.junit.jupiter.api.Assertions.*;

import com.hyunchang.webapp.service.IncidentService;
import org.junit.jupiter.api.*;
import org.springframework.context.annotation.*;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;

class IncidentControllerTest {
    @Configuration
    @EnableMethodSecurity
    static class Fixture {
        @Bean
        IncidentService service() {
            return new IncidentService();
        }

        @Bean
        IncidentController controller(IncidentService service) {
            return new IncidentController(service);
        }
    }

    @Test
    void rejectsAnonymousAndNonAdminForBothOperations() {
        try (var context = new AnnotationConfigApplicationContext(Fixture.class)) {
            var controller = context.getBean(IncidentController.class);
            assertThrows(AuthenticationCredentialsNotFoundException.class, controller::list);
            assertThrows(
                    AuthenticationCredentialsNotFoundException.class,
                    () -> controller.dismiss("id"));
            SecurityContextHolder.getContext()
                    .setAuthentication(
                            new UsernamePasswordAuthenticationToken(
                                    "alice",
                                    "unused",
                                    AuthorityUtils.createAuthorityList("ROLE_USER")));
            assertThrows(AccessDeniedException.class, controller::list);
            assertThrows(AccessDeniedException.class, () -> controller.dismiss("id"));
            SecurityContextHolder.getContext()
                    .setAuthentication(
                            new UsernamePasswordAuthenticationToken(
                                    "alice",
                                    "unused",
                                    AuthorityUtils.createAuthorityList("ROLE_ADMIN")));
            assertNotNull(controller.list().getBody());
            assertNotNull(controller.dismiss("id").getBody());
        }
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void usesAuthenticatedOwnerAndDisablesResponseCaching() {
        var service = new IncidentService();
        service.observe("alice", "GET", "/api/tasks", 500);
        service.observe("bob", "GET", "/api/tasks", 500);
        var bobId = service.list("bob").getFirst().id();
        SecurityContextHolder.getContext()
                .setAuthentication(
                        new UsernamePasswordAuthenticationToken(
                                "alice",
                                "unused",
                                AuthorityUtils.createAuthorityList("ROLE_ADMIN")));
        var controller = new IncidentController(service);
        assertEquals(1, controller.list().getBody().size());
        assertEquals("no-store", controller.list().getHeaders().getCacheControl());
        assertEquals(1, controller.dismiss(bobId).getBody().size());
        assertEquals(1, service.list("bob").size());
        assertEquals(
                "hasRole('ADMIN')",
                IncidentController.class.getAnnotation(PreAuthorize.class).value());
    }
}
