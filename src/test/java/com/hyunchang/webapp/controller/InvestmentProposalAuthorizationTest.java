package com.hyunchang.webapp.controller;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.hyunchang.webapp.common.security.MenuAccessGuard;
import com.hyunchang.webapp.dto.InvestmentProposalDtos.Confirmation;
import com.hyunchang.webapp.service.InvestmentProposalService;
import java.util.List;
import org.junit.jupiter.api.*;
import org.springframework.context.annotation.*;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.*;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

class InvestmentProposalAuthorizationTest {
    @Configuration
    @EnableMethodSecurity
    static class Fixture {
        @Bean
        InvestmentProposalService service() {
            return mock(InvestmentProposalService.class);
        }

        @Bean
        MenuAccessGuard access() {
            return mock(MenuAccessGuard.class);
        }

        @Bean
        InvestmentProposalController controller(
                InvestmentProposalService service, MenuAccessGuard access) {
            return new InvestmentProposalController(service, access);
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
                                "current-admin",
                                "unused",
                                List.of(new SimpleGrantedAuthority("ROLE_" + role))));
    }

    @Test
    void allProposalReadsAndMutationsRequireAdminAndMenuAndDeriveIdentityServerSide() {
        try (var c = new AnnotationConfigApplicationContext(Fixture.class)) {
            var controller = c.getBean(InvestmentProposalController.class);
            var service = c.getBean(InvestmentProposalService.class);
            var access = c.getBean(MenuAccessGuard.class);
            var consent = new Confirmation("START_PAPER_OBSERVATION");
            List<Runnable> calls =
                    List.of(
                            () -> controller.list("US"),
                            () -> controller.generate("US", consent),
                            () -> controller.approve("US", 7L, consent),
                            () -> controller.reject("US", 7L));
            for (var call : calls)
                assertThrows(AuthenticationCredentialsNotFoundException.class, call::run);
            login("USER");
            for (var call : calls) assertThrows(AccessDeniedException.class, call::run);
            login("ADMIN");
            calls.forEach(Runnable::run);
            verifyNoInteractions(service);
            when(access.hasAccess("/portfolio")).thenReturn(true);
            calls.forEach(Runnable::run);
            verify(service).list("current-admin", "US");
            verify(service).generate("current-admin", "US", consent.confirmation());
            verify(service).approve("current-admin", "US", 7L, consent.confirmation());
            verify(service).reject("current-admin", "US", 7L);
            assertEquals("no-store", controller.list("US").getHeaders().getCacheControl());
        }
    }
}
