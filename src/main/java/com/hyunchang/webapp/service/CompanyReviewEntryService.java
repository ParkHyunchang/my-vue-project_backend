package com.hyunchang.webapp.service;

import com.hyunchang.webapp.dto.CompanyReviewEntryDtos.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.Clock;
import java.util.*;
import org.springframework.beans.factory.annotation.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.*;
import org.springframework.security.core.*;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/** Process-local, short-lived handoff; raw tickets and passwords are never retained. */
@Service
public class CompanyReviewEntryService {
    private final AuthenticationManager authentication;
    private final String owner;
    private final Clock clock;
    private final SecureRandom random;
    private final Deque<Entry> entries = new ArrayDeque<>();
    private int failures;
    private long failureWindow;

    @Autowired
    public CompanyReviewEntryService(
            AuthenticationManager authentication, @Value("${COMPANY_WORKER_OWNER:}") String owner) {
        this(authentication, owner, Clock.systemUTC(), new SecureRandom());
    }

    CompanyReviewEntryService(
            AuthenticationManager authentication, String owner, Clock clock, SecureRandom random) {
        this.authentication = authentication;
        this.owner = owner;
        this.clock = clock;
        this.random = random;
    }

    public synchronized Ticket issue(String currentOwner, String password) {
        requireOwner(currentOwner);
        long now = clock.millis();
        if (now - failureWindow >= 900_000 || now < failureWindow) {
            failures = 0;
            failureWindow = now;
        }
        if (failures >= 5)
            throw error(HttpStatus.TOO_MANY_REQUESTS, "본인 확인 시도가 많습니다. 15분 후 다시 시도하세요.");
        if (password == null || password.isEmpty() || password.length() > 256)
            throw error(HttpStatus.BAD_REQUEST, "현재 비밀번호를 입력하세요.");
        var credentials = UsernamePasswordAuthenticationToken.unauthenticated(owner, password);
        Authentication verified = null;
        try {
            verified = authentication.authenticate(credentials);
            if (verified == null
                    || !verified.isAuthenticated()
                    || !owner.equals(verified.getName())
                    || verified.getAuthorities().stream()
                            .noneMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()))) {
                throw new BadCredentialsException("Reauthentication failed");
            }
        } catch (AuthenticationException e) {
            if (failures == 0) failureWindow = now;
            failures++;
            throw error(HttpStatus.FORBIDDEN, "본인 확인에 실패했습니다.");
        } catch (RuntimeException e) {
            // Do not propagate provider exceptions that may contain credentials or request data.
            throw error(HttpStatus.SERVICE_UNAVAILABLE, "본인 확인을 처리할 수 없습니다. 다시 시도하세요.");
        } finally {
            credentials.eraseCredentials();
            if (verified instanceof CredentialsContainer container) container.eraseCredentials();
        }
        failures = 0;
        failureWindow = now;
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String ticket = HexFormat.of().formatHex(bytes);
        Arrays.fill(bytes, (byte) 0);
        prune(now);
        while (entries.size() >= 5) entries.removeFirst();
        entries.addLast(new Entry(digest(ticket), clock.millis() + 90_000));
        return new Ticket(ticket);
    }

    public synchronized List<Entry> entries(String currentOwner) {
        requireOwner(currentOwner);
        prune(clock.millis());
        return List.copyOf(entries);
    }

    private void prune(long now) {
        entries.removeIf(entry -> entry.expires() <= now);
    }

    private void requireOwner(String currentOwner) {
        if (owner == null || owner.isBlank() || !owner.equals(currentOwner))
            throw error(HttpStatus.FORBIDDEN, "리뷰데스크 관리자 입장 대상이 아닙니다.");
    }

    private static String digest(String ticket) {
        try {
            return HexFormat.of()
                    .formatHex(
                            MessageDigest.getInstance("SHA-256")
                                    .digest(ticket.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable");
        }
    }

    private static ResponseStatusException error(HttpStatus status, String message) {
        return new ResponseStatusException(status, message);
    }
}
