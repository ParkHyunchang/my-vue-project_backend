package com.hyunchang.webapp.config;

import static org.junit.jupiter.api.Assertions.*;

import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.*;
import org.springframework.mock.web.*;
import org.springframework.security.core.context.SecurityContextHolder;

class CompanyWorkerSecurityTest {
    static final String TOKEN = "synthetic-worker-token-for-tests-only-12345";

    @Test
    void missingWeakWrongTokenOrMissingOwnerCannotAuthenticate() throws Exception {
        for (var pair :
                new String[][] {{"", "alice"}, {"short", "alice"}, {TOKEN, ""}, {TOKEN, "alice"}}) {
            var filter = new CompanyWorkerSecurity.WorkerFilter(pair[0], pair[1]);
            var request = new MockHttpServletRequest("POST", "/api/company-worker/claim");
            request.addHeader("Authorization", "Bearer wrong");
            var response = new MockHttpServletResponse();
            var calls = new AtomicInteger();
            filter.doFilter(request, response, (a, b) -> calls.incrementAndGet());
            assertEquals(401, response.getStatus());
            assertEquals(0, calls.get());
        }
    }

    @Test
    void validTokenHasOnlyWorkerRoleAndFixedOwnerAndContextIsCleared() throws Exception {
        var filter = new CompanyWorkerSecurity.WorkerFilter(TOKEN, "alice");
        var request = new MockHttpServletRequest("POST", "/api/company-worker/claim");
        request.addHeader("Authorization", "Bearer " + TOKEN);
        var response = new MockHttpServletResponse();
        filter.doFilter(
                request,
                response,
                (a, b) -> {
                    var auth = SecurityContextHolder.getContext().getAuthentication();
                    assertEquals("alice", auth.getName());
                    assertEquals("[ROLE_COMPANY_WORKER]", auth.getAuthorities().toString());
                });
        assertNull(SecurityContextHolder.getContext().getAuthentication());
        assertEquals(200, response.getStatus());
    }
}
