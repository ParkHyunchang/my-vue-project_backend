package com.hyunchang.webapp.config;

import static org.junit.jupiter.api.Assertions.*;

import com.hyunchang.webapp.service.IncidentService;
import org.junit.jupiter.api.*;
import org.springframework.mock.web.*;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerMapping;

class IncidentInterceptorTest {
    final IncidentService service = new IncidentService();
    final IncidentInterceptor interceptor = new IncidentInterceptor(service);

    public void endpoint() {}

    HandlerMethod handler() throws Exception {
        return new HandlerMethod(this, getClass().getMethod("endpoint"));
    }

    void login(String role) {
        SecurityContextHolder.getContext()
                .setAuthentication(
                        new UsernamePasswordAuthenticationToken(
                                "alice", "unused", AuthorityUtils.createAuthorityList(role)));
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void recordsOnlyTemplateAndOnceEvenOnErrorRedispatch() throws Exception {
        login("ROLE_ADMIN");
        var request = new MockHttpServletRequest("GET", "/api/tasks/private-user?secret=hidden");
        request.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, "/api/tasks/{id}");
        var response = new MockHttpServletResponse();
        interceptor.preHandle(request, response, handler());
        response.setStatus(503);
        interceptor.afterCompletion(request, response, handler(), null);
        interceptor.afterCompletion(
                request, response, handler(), new RuntimeException("private body"));
        var entry = service.list("alice").getFirst();
        assertEquals("/api/tasks/{id}", entry.route());
        assertEquals(1, entry.count());
        assertEquals(503, entry.status());
    }

    @Test
    void capturesUnhandledExceptionWithoutResponseStatus() throws Exception {
        login("ROLE_ADMIN");
        var request = new MockHttpServletRequest("POST", "/api/tasks");
        request.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, "/api/tasks");
        var response = new MockHttpServletResponse();
        interceptor.preHandle(request, response, handler());
        interceptor.afterCompletion(
                request, response, handler(), new RuntimeException("never stored"));
        assertEquals(500, service.list("alice").getFirst().status());
    }

    @Test
    void ignoresNonAdminAndMissingMappings() throws Exception {
        var request = new MockHttpServletRequest("GET", "/api/tasks");
        request.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, "/api/tasks");
        var response = new MockHttpServletResponse();
        response.setStatus(500);
        login("ROLE_USER");
        interceptor.preHandle(request, response, handler());
        interceptor.afterCompletion(request, response, handler(), null);
        login("ROLE_ADMIN");
        request.removeAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        interceptor.preHandle(request, response, handler());
        interceptor.afterCompletion(request, response, handler(), null);
        assertTrue(service.list("alice").isEmpty());
    }
}
