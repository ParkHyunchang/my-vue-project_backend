package com.hyunchang.webapp.controller;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.hyunchang.webapp.dto.CompanyReviewEntryDtos.*;
import com.hyunchang.webapp.service.CompanyReviewEntryService;
import java.util.List;
import org.junit.jupiter.api.*;
import org.springframework.context.annotation.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.server.ResponseStatusException;

class CompanyReviewEntryControllerTest {
    @Configuration
    @EnableMethodSecurity
    static class Fixture {
        @Bean
        CompanyReviewEntryService service() {
            return mock(CompanyReviewEntryService.class);
        }

        @Bean
        CompanyReviewEntryController controller(CompanyReviewEntryService service) {
            return new CompanyReviewEntryController(service);
        }
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    void login(String role) {
        SecurityContextHolder.getContext()
                .setAuthentication(
                        UsernamePasswordAuthenticationToken.authenticated(
                                "owner",
                                null,
                                List.of(new SimpleGrantedAuthority("ROLE_" + role))));
    }

    @Test
    void issueAndListingHaveSeparateRolesAndFixedAuthenticatedOwner() {
        try (var c = new AnnotationConfigApplicationContext(Fixture.class)) {
            var controller = c.getBean(CompanyReviewEntryController.class);
            var service = c.getBean(CompanyReviewEntryService.class);
            login("USER");
            assertThrows(
                    AccessDeniedException.class,
                    () -> controller.issue(new Request("synthetic-password")));
            assertThrows(AccessDeniedException.class, controller::entries);
            login("ADMIN");
            controller.issue(new Request("synthetic-password"));
            verify(service).issue("owner", "synthetic-password");
            assertThrows(AccessDeniedException.class, controller::entries);
            login("COMPANY_WORKER");
            controller.entries();
            verify(service).entries("owner");
            assertThrows(
                    AccessDeniedException.class,
                    () -> controller.issue(new Request("synthetic-password")));
        }
    }

    @Test
    void successFailuresAndMalformedRequestsAreNoStoreWithoutReflectingInput() throws Exception {
        var service = mock(CompanyReviewEntryService.class);
        var mvc =
                MockMvcBuilders.standaloneSetup(new CompanyReviewEntryController(service)).build();
        login("ADMIN");
        when(service.issue(eq("owner"), anyString())).thenReturn(new Ticket("a".repeat(64)));
        mvc.perform(
                        post("/api/admin/company/review-entry")
                                .contentType("application/json")
                                .content("{\"password\":\"synthetic-password\"}"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.ticket").exists());
        when(service.issue(eq("owner"), anyString()))
                .thenThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "본인 확인에 실패했습니다."));
        mvc.perform(
                        post("/api/admin/company/review-entry")
                                .contentType("application/json")
                                .content("{\"password\":\"synthetic-password\"}"))
                .andExpect(status().isForbidden())
                .andExpect(header().string("Cache-Control", "no-store"));
        var response =
                mvc.perform(
                                post("/api/admin/company/review-entry")
                                        .contentType("application/json")
                                        .content("{\"password\":\"synthetic-private-value\""))
                        .andExpect(status().isBadRequest())
                        .andExpect(header().string("Cache-Control", "no-store"))
                        .andReturn()
                        .getResponse();
        assertFalse(response.getContentAsString().contains("synthetic-private-value"));
        when(service.entries("owner")).thenReturn(List.of(new Entry("b".repeat(64), 90_000)));
        mvc.perform(get("/api/company-worker/review-entries"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$[0].hash").exists())
                .andExpect(jsonPath("$[0].ticket").doesNotExist());
    }
}
