package com.hyunchang.webapp.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.hyunchang.webapp.dto.CompanyReviewEntryDtos.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.security.authentication.*;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.web.server.ResponseStatusException;

class CompanyReviewEntryServiceTest {
    AuthenticationManager authentication = mock(AuthenticationManager.class);
    MutableClock clock = new MutableClock();
    CompanyReviewEntryService service =
            new CompanyReviewEntryService(authentication, "owner", clock, new SecureRandom());

    @BeforeEach
    void setup() {
        when(authentication.authenticate(any()))
                .thenAnswer(
                        i ->
                                UsernamePasswordAuthenticationToken.authenticated(
                                        "owner",
                                        null,
                                        List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));
    }

    @Test
    void ticketUsesUtf8HashExpiresInNinetySecondsAndNeverAppearsInListing() throws Exception {
        String ticket = service.issue("owner", "synthetic-password").ticket();
        assertTrue(ticket.matches("[a-f0-9]{64}"));
        var listed = service.entries("owner");
        assertEquals(1, listed.size());
        assertEquals(clock.millis() + 90_000, listed.getFirst().expires());
        String expected =
                HexFormat.of()
                        .formatHex(
                                MessageDigest.getInstance("SHA-256")
                                        .digest(ticket.getBytes(StandardCharsets.UTF_8)));
        assertTrue(expected.equals(listed.getFirst().hash()));
        assertFalse(listed.toString().contains(ticket));
        clock.now += 89_999;
        assertEquals(1, service.entries("owner").size());
        clock.now++;
        assertTrue(service.entries("owner").isEmpty());
    }

    @Test
    void listingRetainsOnlyFiveLatestHashes() {
        var oldest = service.issue("owner", "synthetic-password");
        String oldestHash = service.entries("owner").getFirst().hash();
        for (int i = 0; i < 6; i++) service.issue("owner", "synthetic-password");
        assertEquals(5, service.entries("owner").size());
        assertTrue(service.entries("owner").stream().noneMatch(e -> e.hash().equals(oldestHash)));
        assertFalse(oldest.toString().contains(oldest.ticket()));
        assertFalse(
                new Request("synthetic-private-value")
                        .toString()
                        .contains("synthetic-private-value"));
    }

    @Test
    void fiveFailuresBlockFurtherAuthenticationForFifteenMinutes() {
        when(authentication.authenticate(any()))
                .thenThrow(new BadCredentialsException("provider-private-detail"));
        for (int i = 0; i < 5; i++)
            assertEquals(
                    403,
                    assertThrows(
                                    ResponseStatusException.class,
                                    () -> service.issue("owner", "synthetic-wrong"))
                            .getStatusCode()
                            .value());
        assertEquals(
                429,
                assertThrows(
                                ResponseStatusException.class,
                                () -> service.issue("owner", "synthetic-wrong"))
                        .getStatusCode()
                        .value());
        verify(authentication, times(5)).authenticate(any());
        clock.now += 900_000;
        assertEquals(
                403,
                assertThrows(
                                ResponseStatusException.class,
                                () -> service.issue("owner", "synthetic-wrong"))
                        .getStatusCode()
                        .value());
        verify(authentication, times(6)).authenticate(any());
    }

    @Test
    void concurrentFailuresCannotBypassLimit() throws Exception {
        when(authentication.authenticate(any()))
                .thenThrow(new BadCredentialsException("unavailable"));
        try (var pool = Executors.newFixedThreadPool(8)) {
            var jobs = new ArrayList<Callable<Integer>>();
            for (int i = 0; i < 20; i++)
                jobs.add(
                        () -> {
                            try {
                                service.issue("owner", "synthetic-wrong");
                                return 200;
                            } catch (ResponseStatusException e) {
                                return e.getStatusCode().value();
                            }
                        });
            int denied = 0, limited = 0;
            for (var result : pool.invokeAll(jobs)) {
                int status = result.get();
                if (status == 403) denied++;
                if (status == 429) limited++;
            }
            assertEquals(5, denied);
            assertEquals(15, limited);
        }
        verify(authentication, times(5)).authenticate(any());
    }

    @Test
    void wrongOwnerMissingConfigurationOrRevokedAdminCannotIssue() {
        assertThrows(
                ResponseStatusException.class, () -> service.issue("other", "synthetic-password"));
        assertThrows(ResponseStatusException.class, () -> service.entries("other"));
        var disabled = new CompanyReviewEntryService(authentication, "", clock, new SecureRandom());
        assertThrows(
                ResponseStatusException.class, () -> disabled.issue("owner", "synthetic-password"));
        verifyNoInteractions(authentication);
        when(authentication.authenticate(any()))
                .thenReturn(
                        UsernamePasswordAuthenticationToken.authenticated(
                                "owner", null, List.of(new SimpleGrantedAuthority("ROLE_USER"))));
        assertEquals(
                403,
                assertThrows(
                                ResponseStatusException.class,
                                () -> service.issue("owner", "synthetic-password"))
                        .getStatusCode()
                        .value());
        assertTrue(service.entries("owner").isEmpty());
    }

    @Test
    void credentialsAreErasedAndProviderFailureDetailsStayPrivate() {
        var received = new ArrayList<UsernamePasswordAuthenticationToken>();
        when(authentication.authenticate(any()))
                .thenAnswer(
                        i -> {
                            received.add(i.getArgument(0));
                            throw new IllegalStateException("synthetic-private-value");
                        });
        var failure =
                assertThrows(
                        ResponseStatusException.class,
                        () -> service.issue("owner", "synthetic-private-value"));
        assertEquals(503, failure.getStatusCode().value());
        assertFalse(failure.toString().contains("synthetic-private-value"));
        assertNull(received.getFirst().getCredentials());
        assertTrue(service.entries("owner").isEmpty());
    }

    static class MutableClock extends Clock {
        long now = 1_000_000;

        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        public Clock withZone(ZoneId zone) {
            return this;
        }

        public Instant instant() {
            return Instant.ofEpochMilli(now);
        }
    }
}
